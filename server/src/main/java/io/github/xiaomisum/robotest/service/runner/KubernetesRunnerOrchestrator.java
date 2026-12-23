package io.github.xiaomisum.robotest.service.runner;

import io.kubernetes.client.custom.Quantity;
import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.ApiException;
import io.kubernetes.client.openapi.apis.AuthorizationV1Api;
import io.kubernetes.client.openapi.apis.BatchV1Api;
import io.kubernetes.client.openapi.apis.VersionApi;
import io.kubernetes.client.openapi.models.V1Container;
import io.kubernetes.client.openapi.models.V1EmptyDirVolumeSource;
import io.kubernetes.client.openapi.models.V1EnvVar;
import io.kubernetes.client.openapi.models.V1Job;
import io.kubernetes.client.openapi.models.V1JobSpec;
import io.kubernetes.client.openapi.models.V1LabelSelectorAttributes;
import io.kubernetes.client.openapi.models.V1ObjectMeta;
import io.kubernetes.client.openapi.models.V1PodSecurityContext;
import io.kubernetes.client.openapi.models.V1PodSpec;
import io.kubernetes.client.openapi.models.V1PodTemplateSpec;
import io.kubernetes.client.openapi.models.V1ResourceAttributes;
import io.kubernetes.client.openapi.models.V1ResourceRequirements;
import io.kubernetes.client.openapi.models.V1SecurityContext;
import io.kubernetes.client.openapi.models.V1SelfSubjectAccessReview;
import io.kubernetes.client.openapi.models.V1SelfSubjectAccessReviewSpec;
import io.kubernetes.client.openapi.models.V1Volume;
import io.kubernetes.client.openapi.models.V1VolumeMount;
import io.kubernetes.client.util.Config;
import org.springframework.stereotype.Component;

import java.io.StringReader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Kubernetes Job/Pod 编排实现（AI UI 详设 4.1）：每批次创建独立 Job（backoffLimit=0、restartPolicy=Never），
 * 一次性任务令牌经环境变量注入；Pod 禁用 SA token 自动挂载、非 root、只读根文件系统、禁止特权；
 * 接入优先集群内 ServiceAccount，不可用时回落 kubeconfig 密文；不直接调用 Rancher API。
 */
@Component
public class KubernetesRunnerOrchestrator implements RunnerOrchestrator {

    public static final String LABEL_JOB_ID = "robotest.runner.jobId";
    public static final String LABEL_TASK_ID = "robotest.runner.taskId";
    private static final String PREFIX = "kubernetes:";
    private static final long RUN_AS_USER = 10001L;

    @Override
    public String type() {
        return AiRunnerConfigService.ORCHESTRATOR_KUBERNETES;
    }

    @Override
    public String provision(RunnerRuntimeConfig config, ProvisionSpec spec) {
        String namespace = requireNamespace(config);
        String jobName = jobName(spec.jobId(), config.heartbeatTimeoutSeconds());
        Map<String, String> labels = Map.of(
                LABEL_JOB_ID, spec.jobId().toString(),
                LABEL_TASK_ID, spec.taskId().toString());
        try {
            ApiClient client = buildClient(config);
            BatchV1Api batch = new BatchV1Api(client);
            V1Job job = buildJob(config, spec, jobName, namespace, labels);
            batch.createNamespacedJob(namespace, job).execute();
            return PREFIX + namespace + "/" + jobName;
        } catch (RunnerOrchestrationException e) {
            throw e;
        } catch (ApiException e) {
            throw new RunnerOrchestrationException("Kubernetes 创建 Job 失败：" + describe(e));
        } catch (Exception e) {
            throw new RunnerOrchestrationException("Kubernetes 创建 Job 失败：" + e.getClass().getSimpleName());
        }
    }

    @Override
    public void destroy(RunnerRuntimeConfig config, String resourceRef) {
        if (resourceRef == null || resourceRef.isBlank()) {
            return;
        }
        if (!resourceRef.startsWith(PREFIX)) {
            throw new RunnerOrchestrationException("Kubernetes 资源引用格式非法");
        }
        String rest = resourceRef.substring(PREFIX.length());
        int slash = rest.indexOf('/');
        if (slash <= 0 || slash == rest.length() - 1) {
            throw new RunnerOrchestrationException("Kubernetes 资源引用格式非法");
        }
        String namespace = rest.substring(0, slash);
        String jobName = rest.substring(slash + 1);
        try {
            ApiClient client = buildClient(config);
            BatchV1Api batch = new BatchV1Api(client);
            batch.deleteNamespacedJob(jobName, namespace)
                    .propagationPolicy("Background")
                    .execute();
        } catch (ApiException e) {
            if (e.getCode() == 404) {
                return;
            }
            throw new RunnerOrchestrationException("Kubernetes 销毁 Job 失败：" + describe(e));
        } catch (RunnerOrchestrationException e) {
            throw e;
        } catch (Exception e) {
            throw new RunnerOrchestrationException("Kubernetes 销毁 Job 失败：" + e.getClass().getSimpleName());
        }
    }

    @Override
    public HealthResult health(RunnerRuntimeConfig config) {
        long began = System.nanoTime();
        try {
            String namespace = requireNamespace(config);
            ApiClient client = buildClient(config);
            new VersionApi(client).getCode().execute();
            AuthorizationV1Api auth = new AuthorizationV1Api(client);
            requireAllowed(auth, namespace, "jobs", "create");
            requireAllowed(auth, namespace, "jobs", "delete");
            requireAllowed(auth, namespace, "pods", "get");
            requireAllowed(auth, namespace, "secrets", "create");
            long latency = (System.nanoTime() - began) / 1_000_000;
            return new HealthResult(true, "ok", latency);
        } catch (RunnerOrchestrationException e) {
            return new HealthResult(false, e.getMessage(), (System.nanoTime() - began) / 1_000_000);
        } catch (ApiException e) {
            return new HealthResult(false, "Kubernetes 连接失败：" + describe(e),
                    (System.nanoTime() - began) / 1_000_000);
        } catch (Exception e) {
            return new HealthResult(false, "Kubernetes 连接失败：" + e.getClass().getSimpleName(),
                    (System.nanoTime() - began) / 1_000_000);
        }
    }

    @Override
    public Capacity capacity(RunnerRuntimeConfig config) {
        return new Capacity(config.maxConcurrent(), 0, config.maxConcurrent());
    }

    private void requireAllowed(AuthorizationV1Api auth, String namespace, String resource, String verb)
            throws ApiException {
        V1ResourceAttributes attributes = new V1ResourceAttributes()
                .namespace(namespace)
                .resource(resource)
                .verb(verb)
                .labelSelector(new V1LabelSelectorAttributes().rawSelector(LABEL_JOB_ID));
        V1SelfSubjectAccessReview review = new V1SelfSubjectAccessReview()
                .spec(new V1SelfSubjectAccessReviewSpec().resourceAttributes(attributes));
        V1SelfSubjectAccessReview result = auth.createSelfSubjectAccessReview(review).execute();
        boolean allowed = result.getStatus() != null && Boolean.TRUE.equals(result.getStatus().getAllowed());
        if (!allowed) {
            throw new RunnerOrchestrationException("Kubernetes 权限不足：" + verb + " " + resource
                    + " in namespace " + namespace);
        }
    }

    private static V1Job buildJob(RunnerRuntimeConfig config, ProvisionSpec spec, String jobName,
                                  String namespace, Map<String, String> labels) {
        Map<String, Quantity> limits = new LinkedHashMap<>();
        limits.put("cpu", new Quantity(config.cpuLimit().stripTrailingZeros().toPlainString()));
        limits.put("memory", new Quantity(config.memoryLimitMb() + "Mi"));
        Map<String, Quantity> requests = new LinkedHashMap<>();
        requests.put("cpu", new Quantity("100m"));
        requests.put("memory", new Quantity(Math.min(config.memoryLimitMb(), 256) + "Mi"));

        List<V1EnvVar> env = List.of(
                new V1EnvVar().name("ROBOTEST_RUNNER_WS_URL").value(config.runnerWsUrl()),
                new V1EnvVar().name("ROBOTEST_RUNNER_API_BASE_URL").value(config.runnerApiBaseUrl()),
                new V1EnvVar().name("ROBOTEST_RUNNER_PROTOCOL_VERSION").value("v3"),
                new V1EnvVar().name("ROBOTEST_RUNNER_MAX_FRAME_BYTES")
                        .value(String.valueOf(config.maxFrameBytes())),
                new V1EnvVar().name("ROBOTEST_RUNNER_LOG_LEVEL").value("info"),
                new V1EnvVar().name("ROBOTEST_RUNNER_HEADLESS").value("true"),
                new V1EnvVar().name("ROBOTEST_RUNNER_TASK_TOKEN").value(spec.taskToken()));

        V1Container container = new V1Container()
                .name("runner")
                .image(config.runnerImage())
                .imagePullPolicy("IfNotPresent")
                .env(env)
                .resources(new V1ResourceRequirements().limits(limits).requests(requests))
                .securityContext(new V1SecurityContext()
                        .allowPrivilegeEscalation(false)
                        .privileged(false)
                        .readOnlyRootFilesystem(true)
                        .runAsNonRoot(true)
                        .runAsUser(RUN_AS_USER))
                .volumeMounts(List.of(new V1VolumeMount().name("tmp").mountPath("/tmp")));

        V1PodSpec podSpec = new V1PodSpec()
                .restartPolicy("Never")
                .automountServiceAccountToken(false)
                .securityContext(new V1PodSecurityContext()
                        .runAsNonRoot(true)
                        .runAsUser(RUN_AS_USER)
                        .fsGroup(RUN_AS_USER))
                .containers(List.of(container))
                .volumes(List.of(new V1Volume()
                        .name("tmp")
                        .emptyDir(new V1EmptyDirVolumeSource())));

        return new V1Job()
                .apiVersion("batch/v1")
                .kind("Job")
                .metadata(new V1ObjectMeta().name(jobName).namespace(namespace).labels(labels))
                .spec(new V1JobSpec()
                        .backoffLimit(0)
                        .ttlSecondsAfterFinished(config.k8sJobTtlSeconds())
                        .template(new V1PodTemplateSpec()
                                .metadata(new V1ObjectMeta().labels(labels))
                                .spec(podSpec)));
    }

    private static String jobName(java.util.UUID jobId, int heartbeatTimeoutSeconds) {
        String compact = jobId.toString().replace("-", "");
        String name = "robotest-runner-" + compact;
        return name.length() <= 63 ? name : name.substring(0, 63);
    }

    private static String requireNamespace(RunnerRuntimeConfig config) {
        if (config.k8sNamespace() == null || config.k8sNamespace().isBlank()) {
            throw new RunnerOrchestrationException("Kubernetes 命名空间未配置");
        }
        return config.k8sNamespace();
    }

    /**
     * 集群内 ServiceAccount 优先（useInClusterSa=true），不可用或显式关闭时回落 kubeconfig 密文。
     */
    static ApiClient buildClient(RunnerRuntimeConfig config) {
        if (config.k8sUseInClusterSa()) {
            try {
                return Config.fromCluster();
            } catch (Exception ignored) {
                // 集群外运行或 SA 不可用时回落 kubeconfig
            }
        }
        if (config.k8sKubeconfig() == null || config.k8sKubeconfig().isBlank()) {
            throw new RunnerOrchestrationException("Kubernetes 缺少可用接入方式（集群内 ServiceAccount 或 kubeconfig）");
        }
        try {
            return Config.fromConfig(new StringReader(config.k8sKubeconfig()));
        } catch (Exception e) {
            throw new RunnerOrchestrationException("Kubernetes kubeconfig 解析失败");
        }
    }

    private static String describe(ApiException e) {
        return "ApiException(status=" + e.getCode() + ")";
    }
}
