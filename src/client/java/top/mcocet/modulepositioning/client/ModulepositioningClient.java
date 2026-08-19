package top.mcocet.modulepositioning.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * ModulePositioning 客户端主类
 * 负责初始化配置、启动外部控制台进程、运行 Socket 命令服务器
 */
public class ModulepositioningClient implements ClientModInitializer {

    public static final int SOCKET_PORT = 29682; // 固定端口，外部控制台连接用
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("modulepositioning.json");
    private static final Path GAME_DIR = FabricLoader.getInstance().getGameDir();

    private ModConfig config;
    private final ConcurrentLinkedQueue<Runnable> mainThreadTasks = new ConcurrentLinkedQueue<>();

    @Override
    public void onInitializeClient() {
        loadConfig();

        // 启动 Socket 命令服务器（在独立线程中运行）
        startCommandServer();

        // 启动外部控制台进程（绕过 headless 限制）
        ExternalConsoleLauncher.launch(GAME_DIR, CONFIG_PATH, SOCKET_PORT);

        // 注册 tick 事件，将主线程任务队列中的任务放到游戏主线程执行
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            Runnable task;
            while ((task = mainThreadTasks.poll()) != null) {
                task.run();
            }
        });
    }

    /**
     * 启动 Socket 命令服务器，监听外部控制台的连接和命令
     */
    private void startCommandServer() {
        Thread serverThread = new Thread(() -> {
            try (ServerSocket serverSocket = new ServerSocket(SOCKET_PORT)) {
                System.out.println("[ModulePositioning] 命令服务器已启动，端口: " + SOCKET_PORT);

                while (!Thread.currentThread().isInterrupted()) {
                    try (Socket clientSocket = serverSocket.accept();
                         BufferedReader in = new BufferedReader(new InputStreamReader(clientSocket.getInputStream(), "UTF-8"));
                         PrintWriter out = new PrintWriter(new OutputStreamWriter(clientSocket.getOutputStream(), "UTF-8"), true)) {

                        String commandLine = in.readLine();
                        if (commandLine == null || commandLine.isEmpty()) continue;

                        System.out.println("[ModulePositioning] 收到命令: " + commandLine);
                        String response = handleCommand(commandLine);
                        out.println(response);
                        out.println("<<END>>"); // 响应结束标记

                    } catch (IOException e) {
                        System.err.println("[ModulePositioning] 客户端连接处理错误: " + e.getMessage());
                    }
                }
            } catch (IOException e) {
                System.err.println("[ModulePositioning] 命令服务器启动失败: " + e.getMessage());
            }
        }, "ModulePositioning-Server");
        serverThread.setDaemon(true);
        serverThread.start();
    }

    /**
     * 处理外部控制台发送的命令
     * 命令格式: COMMAND|arg1|arg2|...
     */
    private String handleCommand(String commandLine) {
        String[] parts = commandLine.split("\\|", -1);
        if (parts.length == 0) return "ERROR|无效命令";

        String command = parts[0];
        String arg = parts.length > 1 ? parts[1] : "";

        switch (command) {
            case "LIST":
                return handleList();
            case "QUERY":
                return handleQuery(arg);
            case "DUMP":
                return handleDump(arg);
            case "DUMP_CLASS":
                return handleDumpClass(arg);
            case "NATIVE_SCAN":
                return handleNativeScan(arg);
            case "STACK":
                return handleStack();
            default:
                return "ERROR|未知命令: " + command;
        }
    }

    private String handleList() {
        StringBuilder sb = new StringBuilder();
        Collection<ModContainer> mods = FabricLoader.getInstance().getAllMods();
        for (ModContainer mod : mods) {
            var meta = mod.getMetadata();
            String type = ModInspector.isNestedMod(mod) ? "NESTED" : "NORMAL";
            sb.append(meta.getId()).append("|")
              .append(meta.getVersion().getFriendlyString()).append("|")
              .append(meta.getName()).append("|")
              .append(type).append("\n");
        }
        return sb.toString();
    }

    private String handleQuery(String modId) {
        Optional<ModContainer> modOpt = FabricLoader.getInstance().getModContainer(modId);
        if (modOpt.isEmpty()) return "ERROR|未找到模组: " + modId;

        ModContainer mod = modOpt.get();
        var meta = mod.getMetadata();
        StringBuilder sb = new StringBuilder();

        sb.append("========== 基本信息 ==========\n");
        sb.append("模组ID: ").append(meta.getId()).append("\n");
        sb.append("名称: ").append(meta.getName()).append("\n");
        sb.append("版本: ").append(meta.getVersion().getFriendlyString()).append("\n");
        sb.append("描述: ").append(meta.getDescription()).append("\n");
        sb.append("类型: ").append(ModInspector.isNestedMod(mod) ? "NESTED (内嵌)" : "NORMAL").append("\n\n");

        sb.append("========== 物理路径 ==========\n");
        List<String> paths = ModInspector.getModPhysicalPaths(mod);
        for (String p : paths) sb.append(p).append("\n");
        sb.append("\n");

        sb.append("========== 主类 / Entrypoints ==========\n");
        List<String> mainClasses = ModInspector.getModMainClasses(mod);
        for (String cls : mainClasses) sb.append(cls).append("\n");
        sb.append("\n");

        sb.append("========== 作者 ==========\n");
        meta.getAuthors().forEach(a -> sb.append("  - ").append(a.getName()).append("\n"));
        sb.append("\n");

        sb.append("========== 依赖 ==========\n");
        List<String> deps = ModInspector.getModDependencies(mod);
        if (deps.isEmpty()) sb.append("(无)\n");
        else deps.forEach(d -> sb.append("  - ").append(d).append("\n"));
        sb.append("\n");

        sb.append("========== 许可证 ==========\n");
        sb.append(String.join(", ", meta.getLicense())).append("\n");

        return sb.toString();
    }

    private String handleDump(String modId) {
        Optional<ModContainer> modOpt = FabricLoader.getInstance().getModContainer(modId);
        if (modOpt.isEmpty()) return "ERROR|未找到模组: " + modId;

        try {
            Path destJar = GAME_DIR.resolve(modId + "-dump.jar");
            JarDumper.dumpModJar(modOpt.get(), destJar);
            return "OK|JAR 已转储到: " + destJar;
        } catch (Exception e) {
            return "ERROR|转储失败: " + e.getMessage();
        }
    }

    /**
     * 从 JVM 内存中转储指定模组的类字节码为 ZIP 压缩包
     * 适用于 NESTED 类型或没有实体 JAR 的模组
     */
    private String handleDumpClass(String modId) {
        Optional<ModContainer> modOpt = FabricLoader.getInstance().getModContainer(modId);
        if (modOpt.isEmpty()) return "ERROR|未找到模组: " + modId;

        try {
            Path destZip = GAME_DIR.resolve(modId + "-classes.zip");
            ClassDumper.dumpModClasses(modOpt.get(), destZip);
            return "OK|类字节码已转储到: " + destZip;
        } catch (Exception e) {
            return "ERROR|类转储失败: " + e.getMessage();
        }
    }

    private String handleNativeScan(String modId) {
        Optional<ModContainer> modOpt = FabricLoader.getInstance().getModContainer(modId);
        if (modOpt.isEmpty()) return "ERROR|未找到模组: " + modId;

        try {
            JniInspector.JniScanResult result = JniInspector.scanMod(modOpt.get());
            return result.toFormattedString();
        } catch (Exception e) {
            return "ERROR|JNI 扫描失败: " + e.getMessage();
        }
    }

    private String handleStack() {
        StringBuilder sb = new StringBuilder();
        sb.append("========== 线程堆栈信息 ==========\n\n");
        Map<Thread, StackTraceElement[]> stacks = Thread.getAllStackTraces();
        for (Map.Entry<Thread, StackTraceElement[]> entry : stacks.entrySet()) {
            Thread t = entry.getKey();
            sb.append("\"").append(t.getName()).append("\" ");
            sb.append("(ID: ").append(t.getId()).append(", 状态: ").append(t.getState()).append(")\n");
            for (StackTraceElement el : entry.getValue()) {
                sb.append("    at ").append(el.toString()).append("\n");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    /**
     * 加载配置文件，如果不存在则创建默认配置
     */
    private void loadConfig() {
        if (Files.exists(CONFIG_PATH)) {
            try (Reader reader = Files.newBufferedReader(CONFIG_PATH)) {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[1024];
                int n;
                while ((n = reader.read(buf)) > 0) sb.append(buf, 0, n);
                String json = sb.toString().trim();
                if (json.contains("\"targetModId\"")) {
                    int start = json.indexOf("\"targetModId\"") + 15;
                    start = json.indexOf("\"", start) + 1;
                    int end = json.indexOf("\"", start);
                    config = new ModConfig(json.substring(start, end));
                } else {
                    config = new ModConfig();
                }
            } catch (IOException e) {
                System.err.println("[ModulePositioning] 读取配置失败: " + e.getMessage());
                config = new ModConfig();
            }
        } else {
            config = new ModConfig();
            saveConfig();
        }
    }

    /**
     * 保存配置到文件
     */
    public void saveConfig() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            try (Writer writer = Files.newBufferedWriter(CONFIG_PATH)) {
                writer.write("{\"targetModId\":\"" + config.targetModId + "\"}");
            }
        } catch (IOException e) {
            System.err.println("[ModulePositioning] 保存配置失败: " + e.getMessage());
        }
    }

    /**
     * 配置数据类
     */
    public static class ModConfig {
        public String targetModId = "mod-id";

        public ModConfig() {}

        public ModConfig(String targetModId) {
            this.targetModId = targetModId;
        }
    }
}
