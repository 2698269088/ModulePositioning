package top.mcocet.modulepositioning.client;

import java.io.*;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 外部控制台启动器
 * 负责启动一个独立的 Java 进程来显示控制台窗口，绕过 Minecraft 的 headless 限制
 */
public class ExternalConsoleLauncher {

    /**
     * 启动外部控制台进程
     * 使用当前运行的 Java 可执行文件启动一个独立的 GUI 进程
     */
    public static void launch(Path gameDir, Path configPath, int socketPort) {
        try {
            String javaHome = System.getProperty("java.home");
            String javaBin = javaHome + File.separator + "bin" + File.separator + "java";
            if (System.getProperty("os.name").toLowerCase().contains("win")) {
                javaBin += ".exe";
            }

            // 获取当前模组的 jar 路径（包含 ExternalConsoleApp）
            String modJarPath = getModJarPath();
            if (modJarPath == null) {
                System.err.println("[ModulePositioning] 无法获取模组 JAR 路径，外部控制台启动失败");
                return;
            }

            // 构建启动命令
            ProcessBuilder pb = new ProcessBuilder(
                javaBin,
                "-cp", modJarPath,
                "top.mcocet.modulepositioning.client.ExternalConsoleApp",
                gameDir.toString(),
                configPath.toString(),
                String.valueOf(socketPort)
            );

            // 重定向输出到文件，避免阻塞
            Path logDir = gameDir.resolve("logs");
            Files.createDirectories(logDir);
            pb.redirectOutput(logDir.resolve("modulepositioning-console.log").toFile());
            pb.redirectError(logDir.resolve("modulepositioning-console-error.log").toFile());

            Process process = pb.start();
            System.out.println("[ModulePositioning] 外部控制台进程已启动 (PID: " + process.pid() + ")");

        } catch (Exception e) {
            System.err.println("[ModulePositioning] 启动外部控制台失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 获取当前模组 JAR 文件的路径
     */
    private static String getModJarPath() {
        try {
            // 通过当前类的 ClassLoader 获取 JAR 路径
            java.net.URL url = ExternalConsoleLauncher.class.getProtectionDomain()
                .getCodeSource().getLocation();
            if (url != null) {
                return new File(url.toURI()).getAbsolutePath();
            }
        } catch (Exception e) {
            System.err.println("[ModulePositioning] 获取 JAR 路径失败: " + e.getMessage());
        }
        return null;
    }
}
