package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentConnectionTestRespDTO;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

/**
 * 功能测试环境连接测试（详细设计 3.5.1）。
 * <p>
 * 只读 GET 探测已保存入口 URL，2xx / 3xx 视为可加载；探测通过函数式接缝注入，单测无需真实网络。
 */
public final class FtEnvironmentConnectionTester {

    /** 连接超时与接口域环境测试口径一致 */
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    public static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    private FtEnvironmentConnectionTester() {
    }

    @FunctionalInterface
    public interface HttpProbe {
        int get(String url) throws Exception;
    }

    /** 真实 HTTP GET：不携带任何凭据，跟随常规重定向 */
    public static int httpGet(String url) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    public static FtEnvironmentConnectionTestRespDTO test(List<FtEnvironment.EntryUrl> entries,
            HttpProbe probe) {
        FtEnvironmentConnectionTestRespDTO result = new FtEnvironmentConnectionTestRespDTO();
        long start = System.currentTimeMillis();
        int reachable = 0;
        if (entries != null) {
            for (FtEnvironment.EntryUrl entry : entries) {
                FtEnvironmentConnectionTestRespDTO.Item item = probe(entry, probe);
                if (Boolean.TRUE.equals(item.getSuccess())) {
                    reachable++;
                }
                result.getItems().add(item);
            }
        }
        result.setTotal(result.getItems().size());
        result.setReachable(reachable);
        result.setSuccess(!result.getItems().isEmpty() && reachable == result.getItems().size());
        result.setDurationMs(System.currentTimeMillis() - start);
        return result;
    }

    private static FtEnvironmentConnectionTestRespDTO.Item probe(FtEnvironment.EntryUrl entry,
            HttpProbe probe) {
        FtEnvironmentConnectionTestRespDTO.Item item = new FtEnvironmentConnectionTestRespDTO.Item();
        item.setName(entry.getName());
        item.setUrl(entry.getUrl());
        long start = System.currentTimeMillis();
        try {
            int statusCode = probe.get(entry.getUrl());
            item.setStatusCode(statusCode);
            boolean ok = statusCode >= 200 && statusCode < 400;
            item.setSuccess(ok);
            item.setMessage(ok ? "连接成功" : "HTTP " + statusCode);
        } catch (Exception e) {
            item.setSuccess(false);
            String message = e.getCause() != null && e.getCause().getMessage() != null
                    ? e.getCause().getMessage() : e.getMessage();
            item.setMessage(message == null || message.isBlank() ? e.getClass().getSimpleName() : message);
        } finally {
            item.setDurationMs(System.currentTimeMillis() - start);
        }
        return item;
    }
}
