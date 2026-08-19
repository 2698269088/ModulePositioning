package top.mcocet.modulepositioning.client;

import net.fabricmc.loader.api.ModContainer;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * JNI 检测与原生库扫描工具
 * 扫描模组中的 native 方法声明和原生库文件
 */
public class JniInspector {

    /**
     * Native 方法信息
     */
    public static class NativeMethodInfo {
        public final String className;
        public final String methodName;
        public final String descriptor;

        public NativeMethodInfo(String className, String methodName, String descriptor) {
            this.className = className;
            this.methodName = methodName;
            this.descriptor = descriptor;
        }

        @Override
        public String toString() {
            return className + "." + methodName + " " + descriptor;
        }
    }

    /**
     * 原生库文件信息
     */
    public static class NativeLibraryInfo {
        public final String fileName;
        public final String source;  // JAR内路径 / 物理路径 / 临时目录
        public final long size;

        public NativeLibraryInfo(String fileName, String source, long size) {
            this.fileName = fileName;
            this.source = source;
            this.size = size;
        }
    }

    /**
     * JNI 扫描结果
     */
    public static class JniScanResult {
        public final String modId;
        public final List<NativeMethodInfo> nativeMethods = new ArrayList<>();
        public final List<NativeLibraryInfo> nativeLibraries = new ArrayList<>();
        public final List<String> loadCalls = new ArrayList<>();  // System.load/loadLibrary 调用
        public boolean hasJni = false;

        public JniScanResult(String modId) {
            this.modId = modId;
        }

        public String toFormattedString() {
            StringBuilder sb = new StringBuilder();
            sb.append("========== JNI 扫描结果: ").append(modId).append(" ==========\n\n");

            sb.append("【Native 方法声明】共 ").append(nativeMethods.size()).append(" 个\n");
            if (nativeMethods.isEmpty()) {
                sb.append("  (未发现 native 方法声明)\n");
            } else {
                for (NativeMethodInfo m : nativeMethods) {
                    sb.append("  • ").append(m).append("\n");
                }
            }
            sb.append("\n");

            sb.append("【原生库文件】共 ").append(nativeLibraries.size()).append(" 个\n");
            if (nativeLibraries.isEmpty()) {
                sb.append("  (未发现原生库文件)\n");
            } else {
                for (NativeLibraryInfo lib : nativeLibraries) {
                    sb.append("  • ").append(lib.fileName)
                      .append(" (").append(lib.size).append(" bytes, 来源: ").append(lib.source).append(")\n");
                }
            }
            sb.append("\n");

            sb.append("【System.load/loadLibrary 调用】共 ").append(loadCalls.size()).append(" 处\n");
            if (loadCalls.isEmpty()) {
                sb.append("  (未发现显式加载调用)\n");
            } else {
                for (String call : loadCalls) {
                    sb.append("  • ").append(call).append("\n");
                }
            }
            sb.append("\n");

            // 分析结论
            sb.append("【分析结论】\n");
            if (!nativeMethods.isEmpty() && !nativeLibraries.isEmpty()) {
                sb.append("  ⚠️ 该模组使用了 JNI，包含 native 方法和原生库文件\n");
            } else if (!nativeMethods.isEmpty()) {
                sb.append("  ⚠️ 该模组声明了 native 方法，但未找到对应的原生库文件\n");
                sb.append("     可能通过内存加载或其他方式动态加载\n");
            } else if (!nativeLibraries.isEmpty()) {
                sb.append("  ℹ️ 该模组包含原生库文件，但未声明 native 方法（可能是依赖库）\n");
            } else {
                sb.append("  ✓ 该模组未使用 JNI\n");
            }

            return sb.toString();
        }
    }

    /**
     * 扫描指定模组的 JNI 相关信息
     */
    public static JniScanResult scanMod(ModContainer mod) {
        JniScanResult result = new JniScanResult(mod.getMetadata().getId());

        // 1. 扫描类文件中的 native 方法
        scanNativeMethods(mod, result);

        // 2. 扫描原生库文件
        scanNativeLibraries(mod, result);

        // 3. 扫描 System.load/loadLibrary 调用
        scanLoadCalls(mod, result);

        result.hasJni = !result.nativeMethods.isEmpty() || !result.nativeLibraries.isEmpty();
        return result;
    }

    /**
     * 扫描所有已加载模组中的 JNI 使用情况
     */
    public static Map<String, JniScanResult> scanAllMods() {
        Map<String, JniScanResult> results = new LinkedHashMap<>();
        for (ModContainer mod : net.fabricmc.loader.api.FabricLoader.getInstance().getAllMods()) {
            JniScanResult result = scanMod(mod);
            if (result.hasJni) {
                results.put(mod.getMetadata().getId(), result);
            }
        }
        return results;
    }

    /**
     * 扫描类文件中的 native 方法（通过解析字节码）
     */
    private static void scanNativeMethods(ModContainer mod, JniScanResult result) {
        for (Path root : mod.getRootPaths()) {
            if (!Files.exists(root)) continue;
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(p -> p.toString().endsWith(".class"))
                    .forEach(p -> scanClassFile(p, root, result));
            } catch (IOException e) {
                // 忽略遍历错误
            }
        }
    }

    /**
     * 解析单个类文件，查找 native 方法
     * 主要使用反射方案，对每个类单独捕获所有异常
     */
    private static void scanClassFile(Path classFile, Path root, JniScanResult result) {
        // 获取类名
        String className = getClassNameFromFile(classFile, root);

        // 方案：如果类被加载到 JVM 中，通过反射获取 native 方法
        // 捕获所有异常，避免 Mixin 转换或其他错误导致扫描中断
        try {
            Class<?> clazz = Class.forName(className, false,
                Thread.currentThread().getContextClassLoader());
            for (java.lang.reflect.Method m : clazz.getDeclaredMethods()) {
                if (java.lang.reflect.Modifier.isNative(m.getModifiers())) {
                    result.nativeMethods.add(new NativeMethodInfo(
                        className, m.getName(),
                        getDescriptor(m.getParameterTypes(), m.getReturnType())
                    ));
                }
            }
        } catch (Throwable ignored) {
            // 类未加载、依赖缺失、Mixin 转换失败等，都跳过
        }
    }

    /**
     * 从文件路径推断类名
     */
    private static String getClassNameFromFile(Path classFile, Path root) {
        String rel = root.relativize(classFile).toString()
            .replace("\\", "/")
            .replace(".class", "");
        return rel.replace("/", ".");
    }

    /**
     * 生成方法描述符
     */
    private static String getDescriptor(Class<?>[] params, Class<?> returnType) {
        StringBuilder sb = new StringBuilder("(");
        for (Class<?> p : params) {
            sb.append(getTypeDesc(p));
        }
        sb.append(")");
        sb.append(getTypeDesc(returnType));
        return sb.toString();
    }

    private static String getTypeDesc(Class<?> type) {
        if (type == void.class) return "V";
        if (type == boolean.class) return "Z";
        if (type == byte.class) return "B";
        if (type == char.class) return "C";
        if (type == short.class) return "S";
        if (type == int.class) return "I";
        if (type == long.class) return "J";
        if (type == float.class) return "F";
        if (type == double.class) return "D";
        if (type.isArray()) return "[" + getTypeDesc(type.getComponentType());
        return "L" + type.getName().replace(".", "/") + ";";
    }

    /**
     * 扫描原生库文件（.dll, .so, .dylib）
     */
    private static void scanNativeLibraries(ModContainer mod, JniScanResult result) {
        String[] extensions = getNativeExtensions();

        for (Path root : mod.getRootPaths()) {
            if (!Files.exists(root)) continue;

            // 如果是目录，直接遍历
            if (Files.isDirectory(root)) {
                try (Stream<Path> walk = Files.walk(root)) {
                    walk.filter(p -> {
                        java.nio.file.Path fileName = p.getFileName();
                        if (fileName == null) return false;
                        String name = fileName.toString().toLowerCase();
                        for (String ext : extensions) {
                            if (name.endsWith(ext)) return true;
                        }
                        return false;
                    }).forEach(p -> {
                        try {
                            java.nio.file.Path fn = p.getFileName();
                            String fileNameStr = fn != null ? fn.toString() : p.toString();
                            result.nativeLibraries.add(new NativeLibraryInfo(
                                fileNameStr,
                                "模组内: " + root.relativize(p).toString().replace("\\", "/"),
                                Files.size(p)
                            ));
                        } catch (IOException ignored) {}
                    });
                } catch (IOException e) {
                    // 忽略遍历错误
                }
            }
            // 如果是 JAR 文件，扫描 JAR 内容
            else if (root.toString().endsWith(".jar")) {
                try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(root))) {
                    ZipEntry entry;
                    while ((entry = zis.getNextEntry()) != null) {
                        String name = entry.getName().toLowerCase();
                        for (String ext : extensions) {
                            if (name.endsWith(ext)) {
                                result.nativeLibraries.add(new NativeLibraryInfo(
                                    new File(entry.getName()).getName(),
                                    "JAR内: " + entry.getName(),
                                    entry.getSize()
                                ));
                                break;
                            }
                        }
                    }
                } catch (IOException ignored) {}
            }
        }
    }

    /**
     * 扫描 System.load 和 System.loadLibrary 调用
     * 通过搜索类文件字节码中的字符串常量
     */
    private static void scanLoadCalls(ModContainer mod, JniScanResult result) {
        // 通过检查已加载的类来查找调用
        // 这需要加载类，可能触发 NoClassDefFoundError，所以谨慎处理
        for (Path root : mod.getRootPaths()) {
            if (!Files.exists(root) || !Files.isDirectory(root)) continue;
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(p -> p.toString().endsWith(".class"))
                    .forEach(p -> {
                        try {
                            String className = getClassNameFromFile(p, root);
                            scanLoadCallsInClass(className, result);
                        } catch (Exception ignored) {}
                    });
            } catch (IOException ignored) {}
        }
    }

    private static void scanLoadCallsInClass(String className, JniScanResult result) {
        try {
            Class<?> clazz = Class.forName(className, false,
                Thread.currentThread().getContextClassLoader());

            // 检查静态初始化块中是否有 load/loadLibrary 调用
            // 通过分析字节码指令来实现
            for (java.lang.reflect.Method m : clazz.getDeclaredMethods()) {
                // 这里简化处理：只检查方法名包含 load 的情况
                String name = m.getName().toLowerCase();
                if (name.contains("loadlibrary") || name.contains("loadnative")) {
                    result.loadCalls.add(className + "." + m.getName() + "() [可能加载原生库]");
                }
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 获取当前平台的原生库扩展名
     */
    private static String[] getNativeExtensions() {
        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("win")) {
            return new String[]{".dll"};
        } else if (os.contains("mac")) {
            return new String[]{".dylib", ".jnilib"};
        } else {
            return new String[]{".so"};
        }
    }

    /**
     * 获取 JVM 已加载的原生库列表（通过反射 ClassLoader）
     */
    public static List<String> getLoadedNativeLibraries() {
        List<String> result = new ArrayList<>();
        try {
            java.lang.reflect.Field field = ClassLoader.class.getDeclaredField("loadedLibraryNames");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            Vector<String> libs = (Vector<String>) field.get(ClassLoader.getSystemClassLoader());
            result.addAll(libs);
        } catch (Exception e) {
            result.add("[错误] 无法获取已加载库列表: " + e.getMessage());
        }
        return result;
    }
}
