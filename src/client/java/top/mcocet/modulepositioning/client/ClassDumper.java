package top.mcocet.modulepositioning.client;

import net.fabricmc.loader.api.ModContainer;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 类字节码转储工具
 * 从 JVM 内存中提取已加载的类字节码，打包为 ZIP 文件
 * 适用于没有实体 JAR 的 NESTED 类型模组
 */
public class ClassDumper {

    /**
     * 将模组的所有已加载类字节码转储为 ZIP 文件
     */
    public static void dumpModClasses(ModContainer mod, Path destZip) throws Exception {
        String modId = mod.getMetadata().getId();

        // 获取模组的 ClassLoader
        Optional<ClassLoader> classLoaderOpt = ModInspector.getModClassLoader(mod);
        if (classLoaderOpt.isEmpty()) {
            classLoaderOpt = Optional.of(Thread.currentThread().getContextClassLoader());
        }
        ClassLoader classLoader = classLoaderOpt.get();

        // 收集属于该模组的所有类字节码（不加载类，避免 NoClassDefFoundError）
        Map<String, byte[]> classBytecodes = collectModClassBytecodes(mod, classLoader);

        if (classBytecodes.isEmpty()) {
            throw new IOException("未找到属于模组 " + modId + " 的类文件");
        }

        // 创建 ZIP 文件
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(destZip)))) {
            int successCount = 0;

            for (Map.Entry<String, byte[]> entry : classBytecodes.entrySet()) {
                String classPath = entry.getKey(); // 如: meteordevelopment/meteorclient/MeteorClient.class
                byte[] bytecode = entry.getValue();

                ZipEntry zipEntry = new ZipEntry(classPath);
                zos.putNextEntry(zipEntry);
                zos.write(bytecode);
                zos.closeEntry();
                successCount++;
            }

            // 添加元数据文件
            ZipEntry metaEntry = new ZipEntry("META-INF/dump-info.txt");
            zos.putNextEntry(metaEntry);
            String info = "模组ID: " + modId + "\n" +
                         "转储时间: " + java.time.Instant.now() + "\n" +
                         "类数量: " + successCount + "\n" +
                         "注意: 此ZIP包含从JVM提取的字节码，可能缺少部分依赖类\n";
            zos.write(info.getBytes("UTF-8"));
            zos.closeEntry();
        }

        System.out.println("[ClassDumper] 类字节码转储完成: " + destZip +
                          " (共 " + classBytecodes.size() + " 个类)");
    }

    /**
     * 收集模组的所有类字节码，不实际加载类（避免 NoClassDefFoundError）
     */
    private static Map<String, byte[]> collectModClassBytecodes(ModContainer mod, ClassLoader classLoader) {
        Map<String, byte[]> result = new LinkedHashMap<>();
        String modId = mod.getMetadata().getId().toLowerCase();

        // 方法1: 从 ClassLoader 已加载的类中收集（通过反射，不触发类初始化）
        collectFromLoadedClasses(modId, classLoader, result);

        // 方法2: 从模组的 rootPaths 中扫描 .class 文件
        collectFromRootPaths(mod, classLoader, result);

        return result;
    }

    /**
     * 通过反射 ClassLoader 获取已加载的类，提取字节码
     */
    private static void collectFromLoadedClasses(String modId, ClassLoader classLoader, Map<String, byte[]> result) {
        try {
            // 尝试获取 ClassLoader 的 classes 字段（JDK 内部字段，可能不存在）
            java.lang.reflect.Field classesField = findClassesField(classLoader.getClass());
            if (classesField == null) return;

            classesField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Vector<Class<?>> classes = (Vector<Class<?>>) classesField.get(classLoader);

            for (Class<?> clazz : classes) {
                String className = clazz.getName();
                if (!isLikelyModClass(className, modId)) continue;

                String resourcePath = className.replace('.', '/') + ".class";
                if (result.containsKey(resourcePath)) continue;

                byte[] bytecode = getClassBytecode(resourcePath, classLoader);
                if (bytecode != null) {
                    result.put(resourcePath, bytecode);
                }
            }
        } catch (Exception e) {
            System.err.println("[ClassDumper] 从已加载类收集失败: " + e.getMessage());
        }
    }

    /**
     * 查找 classes 字段（可能在父类或不同名称）
     */
    private static java.lang.reflect.Field findClassesField(Class<?> clazz) {
        Class<?> current = clazz;
        while (current != null && current != Object.class) {
            try {
                return current.getDeclaredField("classes");
            } catch (NoSuchFieldException e) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    /**
     * 从模组的 rootPaths 中扫描 .class 文件并提取字节码
     */
    private static void collectFromRootPaths(ModContainer mod, ClassLoader classLoader, Map<String, byte[]> result) {
        for (Path root : mod.getRootPaths()) {
            if (!Files.exists(root)) continue;
            try {
                Files.walk(root)
                    .filter(p -> p.toString().endsWith(".class"))
                    .forEach(p -> {
                        try {
                            String relPath = root.relativize(p).toString().replace("\\", "/");
                            if (result.containsKey(relPath)) return;

                            // 直接读取文件字节码
                            byte[] bytecode = Files.readAllBytes(p);
                            result.put(relPath, bytecode);
                        } catch (IOException e) {
                            System.err.println("[ClassDumper] 读取类文件失败: " + p);
                        }
                    });
            } catch (IOException e) {
                System.err.println("[ClassDumper] 遍历 rootPath 失败: " + e.getMessage());
            }
        }
    }

    /**
     * 判断类名是否可能属于指定模组
     */
    private static boolean isLikelyModClass(String className, String modId) {
        String lowerName = className.toLowerCase();
        String normalizedId = modId.replace("-", "").replace("_", "");

        // 检查包名是否包含模组ID
        if (lowerName.contains(normalizedId)) return true;

        // 检查常见模组包前缀
        String[] prefixes = {"com.", "net.", "me.", "top.", "org.", "io.", "dev."};
        for (String prefix : prefixes) {
            if (lowerName.startsWith(prefix + modId)) return true;
        }

        return false;
    }

    /**
     * 从 ClassLoader 获取类字节码（不加载类）
     */
    private static byte[] getClassBytecode(String resourcePath, ClassLoader classLoader) {
        try (InputStream is = classLoader.getResourceAsStream(resourcePath)) {
            if (is != null) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int n;
                while ((n = is.read(buffer)) > 0) {
                    baos.write(buffer, 0, n);
                }
                return baos.toByteArray();
            }
        } catch (IOException e) {
            System.err.println("[ClassDumper] 读取类字节码失败: " + resourcePath);
        }
        return null;
    }
}
