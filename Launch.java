import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 本地演示入口，用 JDK 源文件模式启动已打包的应用和可选的本地推理服务。
 * @author Codex
 * @since 2026-12-24
 */
class Launch {
    private static final Path JAR = Path.of("target", "case-delta.jar");
    private static final Path SERVER = Path.of(".runtime", "bin", "llama-server.exe");
    private static final Path WEIGHTS = Path.of(".runtime", "Qwen3-0.6B-Q8_0.gguf");

    /**
     * 在前台运行工作台，并在退出时结束由本入口启动的子进程。
     * @param args 预留启动参数
     * @throws IOException 无法读取程序或建立监听
     * @throws InterruptedException 启动过程中被中止
     */
    public static void main(String[] args) throws IOException, InterruptedException {
        if (!Files.isRegularFile(JAR)) {
            System.err.println("Build the project with Maven package first (JDK 21).");
            System.exit(1);
        }
        int port = Integer.parseInt(System.getenv().getOrDefault("CASE_PORT", "18086"));
        try (var check = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) {
            System.out.println("CaseDelta: http://127.0.0.1:" + check.getLocalPort() + "  (Ctrl+C to stop)");
        } catch (BindException occupied) {
            System.err.println("Port " + port + " is in use. Check the running service or set CASE_PORT.");
            System.exit(1);
        }
        String java = ProcessHandle.current().info().command().orElse("java");
        var application = new ProcessBuilder(java, "-Dfile.encoding=UTF-8", "-jar", JAR.toString()).inheritIO();
        if (System.getenv().getOrDefault("CASE_LLM_URL", "").isBlank()
                && Files.isRegularFile(WEIGHTS) && Files.isRegularFile(SERVER)) {
            startModel(application);
        }
        Process process = application.start();
        Runtime.getRuntime().addShutdownHook(new Thread(process::destroy));
        System.exit(process.waitFor());
    }

    private static void startModel(ProcessBuilder application) throws InterruptedException {
        try {
            int port;
            try (var probe = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                port = probe.getLocalPort();
            }
            String url = "http://127.0.0.1:" + port;
            String name = "Qwen3-0.6B-Q8_0";
            Process model = new ProcessBuilder(SERVER.toString(), "-m", WEIGHTS.toString(),
                    "--host", "127.0.0.1", "--port", String.valueOf(port), "--threads", "4",
                    "--parallel", "1", "--ctx-size", "6144", "--n-gpu-layers", "0", "--alias", name,
                    "--reasoning", "off", "--no-webui", "-n", "1100")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            Runtime.getRuntime().addShutdownHook(new Thread(model::destroy));
            var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
            var health = HttpRequest.newBuilder(URI.create(url + "/health")).timeout(Duration.ofSeconds(1)).build();
            for (int attempt = 0; attempt < 40 && model.isAlive(); attempt++) {
                try {
                    if (client.send(health, HttpResponse.BodyHandlers.discarding()).statusCode() == 200) {
                        application.environment().put("CASE_LLM_MODEL", name);
                        application.environment().put("CASE_LLM_URL", url + "/v1/chat/completions");
                        application.environment().remove("CASE_LLM_KEY");
                        System.out.println("Local model ready: " + name);
                        return;
                    }
                } catch (IOException loading) {
                    // The server has not opened its local port yet.
                }
                TimeUnit.MILLISECONDS.sleep(350);
            }
            model.destroy();
        } catch (IOException unavailable) {
            System.err.println("Local model: " + unavailable.getMessage());
        }
        System.err.println("Local model unavailable. A and B remain available.");
    }
}
