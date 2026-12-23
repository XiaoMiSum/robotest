package io.github.xiaomisum.robotest.service.runner;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerResponse;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.AuthConfig;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientConfig;
import com.github.dockerjava.core.DockerClientBuilder;
import com.github.dockerjava.core.util.CertificateUtils;
import com.github.dockerjava.netty.NettyDockerCmdExecFactory;
import com.github.dockerjava.core.SSLConfig;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.springframework.stereotype.Component;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.security.KeyStore;
import java.security.Security;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Docker Engine API 编排实现（AI UI 详设 4.1）：每批次创建一次性 Runner 容器，
 * 标签 robotest.runner.jobId / taskId，限制 CPU/内存/PID，只读根文件系统 + 可写 /tmp，
 * 禁止挂载 docker.sock、非特权；终态幂等停止并删除容器。
 */
@Component
public class DockerRunnerOrchestrator implements RunnerOrchestrator {

    public static final String LABEL_JOB_ID = "robotest.runner.jobId";
    public static final String LABEL_TASK_ID = "robotest.runner.taskId";
    private static final String PREFIX = "docker:";
    private static final String TMPFS_SPEC = "rw,noexec,nosuid,size=256m";

    @Override
    public String type() {
        return AiRunnerConfigService.ORCHESTRATOR_DOCKER;
    }

    @Override
    public String provision(RunnerRuntimeConfig config, ProvisionSpec spec) {
        requireDockerHost(config);
        String containerName = "robotest-runner-" + spec.jobId().toString().replace("-", "");
        try (DockerClient client = buildClient(config)) {
            var cmd = client.createContainerCmd(config.runnerImage())
                    .withName(containerName)
                    .withLabels(Map.of(
                            LABEL_JOB_ID, spec.jobId().toString(),
                            LABEL_TASK_ID, spec.taskId().toString()))
                    .withEnv(buildEnv(config, spec))
                    .withHostConfig(HostConfig.newHostConfig()
                            .withNanoCPUs(config.cpuLimit().movePointRight(9).longValue())
                            .withMemory((long) config.memoryLimitMb() * 1024L * 1024L)
                            .withMemorySwap((long) config.memoryLimitMb() * 1024L * 1024L)
                            .withPidsLimit((long) config.pidsLimit())
                            .withReadonlyRootfs(true)
                            .withTmpFs(Map.of("/tmp", TMPFS_SPEC))
                            .withPrivileged(false)
                            .withAutoRemove(false)
                            .withCapDrop(Capability.ALL));
            AuthConfig auth = registryAuth(config);
            if (auth != null) {
                cmd.withAuthConfig(auth);
            }
            CreateContainerResponse response = cmd.exec();
            String id = response == null ? null : response.getId();
            if (id == null || id.isBlank()) {
                throw new RunnerOrchestrationException("Docker 未返回容器标识");
            }
            try {
                client.startContainerCmd(id).exec();
            } catch (RuntimeException startFailure) {
                safeRemove(client, id);
                throw new RunnerOrchestrationException("Docker 容器启动失败：" + describe(startFailure));
            }
            return PREFIX + id;
        } catch (RunnerOrchestrationException e) {
            throw e;
        } catch (Exception e) {
            throw new RunnerOrchestrationException("Docker 创建容器失败：" + describe(e));
        }
    }

    @Override
    public void destroy(RunnerRuntimeConfig config, String resourceRef) {
        if (resourceRef == null || resourceRef.isBlank()) {
            return;
        }
        if (!resourceRef.startsWith(PREFIX)) {
            throw new RunnerOrchestrationException("Docker 资源引用格式非法");
        }
        String containerId = resourceRef.substring(PREFIX.length());
        requireDockerHost(config);
        try (DockerClient client = buildClient(config)) {
            try {
                client.stopContainerCmd(containerId).withTimeout(5).exec();
            } catch (NotFoundException ignored) {
                // 容器已不存在：幂等成功
                return;
            } catch (RuntimeException stopFailure) {
                // 已停止 / 无法停止时继续尝试强制删除
            }
            safeRemove(client, containerId);
        } catch (NotFoundException ignored) {
            // 幂等成功
        } catch (Exception e) {
            throw new RunnerOrchestrationException("Docker 销毁容器失败：" + describe(e));
        }
    }

    @Override
    public HealthResult health(RunnerRuntimeConfig config) {
        requireDockerHost(config);
        long began = System.nanoTime();
        try (DockerClient client = buildClient(config)) {
            client.pingCmd().exec();
            long latency = (System.nanoTime() - began) / 1_000_000;
            return new HealthResult(true, "ok", latency);
        } catch (Exception e) {
            long latency = (System.nanoTime() - began) / 1_000_000;
            return new HealthResult(false, "Docker 连接失败：" + describe(e), latency);
        }
    }

    @Override
    public Capacity capacity(RunnerRuntimeConfig config) {
        return new Capacity(config.maxConcurrent(), 0, config.maxConcurrent());
    }

    private void safeRemove(DockerClient client, String containerId) {
        try {
            client.removeContainerCmd(containerId).withForce(true).withRemoveVolumes(false).exec();
        } catch (NotFoundException ignored) {
            // 已删除
        }
    }

    private static void requireDockerHost(RunnerRuntimeConfig config) {
        if (config.dockerHost() == null || config.dockerHost().isBlank()) {
            throw new RunnerOrchestrationException("Docker 引擎地址未配置");
        }
    }

    private static List<String> buildEnv(RunnerRuntimeConfig config, ProvisionSpec spec) {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("ROBOTEST_RUNNER_WS_URL", config.runnerWsUrl());
        env.put("ROBOTEST_RUNNER_API_BASE_URL", config.runnerApiBaseUrl());
        env.put("ROBOTEST_RUNNER_PROTOCOL_VERSION", "v3");
        env.put("ROBOTEST_RUNNER_MAX_FRAME_BYTES", String.valueOf(config.maxFrameBytes()));
        env.put("ROBOTEST_RUNNER_LOG_LEVEL", "info");
        env.put("ROBOTEST_RUNNER_HEADLESS", "true");
        env.put("ROBOTEST_RUNNER_TASK_TOKEN", spec.taskToken());
        return env.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList();
    }

    private static AuthConfig registryAuth(RunnerRuntimeConfig config) {
        if (config.dockerRegistryUsername() == null || config.dockerRegistryUsername().isBlank()) {
            return null;
        }
        AuthConfig auth = new AuthConfig()
                .withUsername(config.dockerRegistryUsername())
                .withPassword(config.dockerRegistryPassword());
        if (config.dockerRegistryUrl() != null && !config.dockerRegistryUrl().isBlank()) {
            auth.withRegistryAddress(config.dockerRegistryUrl());
        }
        return auth;
    }

    /** 每次按配置构造客户端，TLS 证书仅在内存中构造 SSLContext，不落盘。 */
    static DockerClient buildClient(RunnerRuntimeConfig config) {
        DefaultDockerClientConfig.Builder builder = DefaultDockerClientConfig.createDefaultConfigBuilder()
                .withDockerHost(config.dockerHost());
        if (config.dockerTlsEnabled()) {
            builder.withDockerTlsVerify(true)
                    .withCustomSslConfig(new InMemorySslConfig(config.dockerTlsCa(),
                            config.dockerTlsCert(), config.dockerTlsKey()));
            if (config.dockerHost() != null && config.dockerHost().startsWith("tcp://")) {
                builder.withDockerHost(config.dockerHost());
            }
        }
        DockerClientConfig clientConfig = builder.build();
        // 采用 docker-java 自带 netty 传输：jersey 传输依赖 javax.ws.rs，与本工程 jakarta 依赖集不兼容（运行期 NoClassDefFoundError）
        NettyDockerCmdExecFactory cmdExecFactory = new NettyDockerCmdExecFactory();
        cmdExecFactory.withConnectTimeout(10_000).withReadTimeout(30_000);
        return DockerClientBuilder.getInstance(clientConfig)
                .withDockerCmdExecFactory(cmdExecFactory)
                .build();
    }

    private static String describe(Throwable e) {
        if (e instanceof com.github.dockerjava.api.exception.DockerException dockerException) {
            return e.getClass().getSimpleName() + "(status=" + dockerException.getHttpStatus() + ")";
        }
        return e.getClass().getSimpleName();
    }

    /** 内存 TLS 配置：PEM 文本直接解析为 KeyStore / TrustStore，不写临时文件。 */
    private static final class InMemorySslConfig implements SSLConfig {
        private final String caPem;
        private final String certPem;
        private final String keyPem;

        InMemorySslConfig(String caPem, String certPem, String keyPem) {
            this.caPem = caPem;
            this.certPem = certPem;
            this.keyPem = keyPem;
        }

        @Override
        public SSLContext getSSLContext() {
            try {
                if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
                    Security.addProvider(new BouncyCastleProvider());
                }
                KeyStore keyStore = CertificateUtils.createKeyStore(keyPem, certPem);
                KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
                kmf.init(keyStore, "docker".toCharArray());
                KeyStore trustStore = CertificateUtils.createTrustStore(caPem);
                TrustManagerFactory tmf = TrustManagerFactory.getInstance(
                        TrustManagerFactory.getDefaultAlgorithm());
                tmf.init(trustStore);
                SSLContext context = SSLContext.getInstance("TLSv1.2");
                context.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
                return context;
            } catch (Exception e) {
                throw new RunnerOrchestrationException("Docker TLS 凭据解析失败");
            }
        }
    }
}
