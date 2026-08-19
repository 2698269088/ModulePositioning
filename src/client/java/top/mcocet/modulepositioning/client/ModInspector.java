package top.mcocet.modulepositioning.client;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.fabricmc.loader.api.metadata.Person;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Mod 信息查询工具类
 * 提供各种查询模组元数据、路径、类信息等能力
 */
public class ModInspector {

    /**
     * 获取所有已加载的模组列表
     */
    public static List<ModInfo> getAllMods() {
        Collection<ModContainer> mods = FabricLoader.getInstance().getAllMods();
        List<ModInfo> result = new ArrayList<>();
        for (ModContainer mod : mods) {
            result.add(new ModInfo(mod));
        }
        return result;
    }

    /**
     * 根据 Mod ID 查询指定模组
     */
    public static Optional<ModInfo> getModById(String modId) {
        return FabricLoader.getInstance().getModContainer(modId).map(ModInfo::new);
    }

    /**
     * 获取模组的物理路径（JAR 文件或目录）
     */
    public static List<String> getModPhysicalPaths(ModContainer mod) {
        List<String> paths = new ArrayList<>();
        ModOrigin origin = mod.getOrigin();

        try {
            List<Path> originPaths = origin.getPaths();
            for (Path p : originPaths) {
                paths.add(p.toAbsolutePath().toString());
            }
        } catch (UnsupportedOperationException e) {
            // NESTED 类型模组
            paths.add("[NESTED] 无法直接获取路径");
            try {
                String parentId = origin.getParentModId();
                Optional<ModContainer> parentOpt = FabricLoader.getInstance().getModContainer(parentId);
                if (parentOpt.isPresent()) {
                    List<Path> parentPaths = parentOpt.get().getOrigin().getPaths();
                    if (!parentPaths.isEmpty()) {
                        paths.add("[母JAR] " + parentPaths.get(0).toAbsolutePath());
                    }
                }
            } catch (Exception ignored) {}
        }

        return paths;
    }

    /**
     * 获取模组的主类（entrypoints）
     * 通过 FabricLoader.getEntrypointContainers 获取
     */
    public static List<String> getModMainClasses(ModContainer mod) {
        List<String> classes = new ArrayList<>();
        String modId = mod.getMetadata().getId();

        for (String type : List.of("client", "server", "main", "fabric-datagen", "fabric-gametest")) {
            try {
                FabricLoader.getInstance().getEntrypointContainers(modId, Object.class)
                    .forEach(container -> {
                        String entryType = container.getEntrypoint().getClass().getName();
                        classes.add("[" + type + "] " + entryType);
                    });
            } catch (Exception ignored) {}
        }

        // 备用方案：从 fabric.mod.json 中直接解析
        if (classes.isEmpty()) {
            classes.addAll(parseEntrypointsFromModJson(mod));
        }

        return classes.isEmpty() ? List.of("(未声明 entrypoints)") : classes;
    }

    /**
     * 从模组的 fabric.mod.json 中解析 entrypoints
     */
    private static List<String> parseEntrypointsFromModJson(ModContainer mod) {
        List<String> result = new ArrayList<>();
        for (Path root : mod.getRootPaths()) {
            Path modJson = root.resolve("fabric.mod.json");
            if (Files.exists(modJson)) {
                try {
                    String content = Files.readString(modJson);
                    // 简单解析 JSON 中的 entrypoints 字段
                    if (content.contains("\"entrypoints\"")) {
                        // 提取所有看起来像类名的字符串
                        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                            "\"(client|server|main|fabric-datagen|fabric-gametest)\"\\s*:\\s*\\[(.*?)\\]",
                            java.util.regex.Pattern.DOTALL
                        );
                        java.util.regex.Matcher matcher = pattern.matcher(content);
                        while (matcher.find()) {
                            String type = matcher.group(1);
                            String entries = matcher.group(2);
                            // 提取引号内的类名
                            java.util.regex.Pattern classPattern = java.util.regex.Pattern.compile("\"([^\"]+)\"");
                            java.util.regex.Matcher classMatcher = classPattern.matcher(entries);
                            while (classMatcher.find()) {
                                String entry = classMatcher.group(1);
                                if (entry.contains(".")) {
                                    result.add("[" + type + "] " + entry);
                                }
                            }
                        }
                    }
                } catch (IOException e) {
                    result.add("[错误] 解析 fabric.mod.json 失败: " + e.getMessage());
                }
                break;
            }
        }
        return result;
    }

    /**
     * 获取模组包含的所有类文件
     */
    public static List<String> getModClasses(ModContainer mod) {
        List<String> classes = new ArrayList<>();
        for (Path root : mod.getRootPaths()) {
            if (!Files.exists(root)) continue;
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(p -> p.toString().endsWith(".class"))
                    .forEach(p -> {
                        String rel = root.relativize(p).toString()
                            .replace("\\", "/")
                            .replace(".class", "")
                            .replace("/", ".");
                        classes.add(rel);
                    });
            } catch (IOException e) {
                classes.add("[错误] 遍历失败: " + e.getMessage());
            }
        }
        return classes;
    }

    /**
     * 获取模组包含的资源文件（非 .class）
     */
    public static List<String> getModResources(ModContainer mod) {
        List<String> resources = new ArrayList<>();
        for (Path root : mod.getRootPaths()) {
            if (!Files.exists(root)) continue;
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(p -> !Files.isDirectory(p) && !p.toString().endsWith(".class"))
                    .forEach(p -> resources.add(root.relativize(p).toString().replace("\\", "/")));
            } catch (IOException e) {
                resources.add("[错误] 遍历失败: " + e.getMessage());
            }
        }
        return resources;
    }

    /**
     * 获取模组的依赖列表
     */
    public static List<String> getModDependencies(ModContainer mod) {
        return mod.getMetadata().getDependencies().stream()
            .map(d -> d.getModId() + " (" + d.getKind().name().toLowerCase() + ")")
            .collect(Collectors.toList());
    }

    /**
     * 检测模组是否为 NESTED 类型（内嵌模组）
     */
    public static boolean isNestedMod(ModContainer mod) {
        return mod.getOrigin().getKind() == ModOrigin.Kind.NESTED;
    }

    /**
     * 获取模组的 ClassLoader
     */
    public static Optional<ClassLoader> getModClassLoader(ModContainer mod) {
        List<String> mainClasses = getModMainClasses(mod);
        for (String entry : mainClasses) {
            String className = entry.replaceAll("\\[.*?\\]\\s*", "");
            try {
                Class<?> clazz = Class.forName(className);
                return Optional.of(clazz.getClassLoader());
            } catch (ClassNotFoundException ignored) {}
        }
        return Optional.empty();
    }

    /**
     * 获取所有已加载的类（通过 ClassLoader 反射）
     */
    public static List<String> getLoadedClasses(ClassLoader classLoader) {
        List<String> result = new ArrayList<>();
        try {
            Field classesField = ClassLoader.class.getDeclaredField("classes");
            classesField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Vector<Class<?>> classes = (Vector<Class<?>>) classesField.get(classLoader);
            for (Class<?> clazz : classes) {
                result.add(clazz.getName());
            }
        } catch (Exception e) {
            result.add("[错误] " + e.getMessage());
        }
        return result;
    }

    /**
     * 从 ClassLoader 中查找属于某个模包的类
     */
    public static List<String> filterClassesByMod(List<String> classes, String modId) {
        String normalizedId = modId.replace("-", "").replace("_", "").toLowerCase();
        return classes.stream()
            .filter(c -> {
                String pkg = c.toLowerCase();
                return pkg.contains(normalizedId)
                    || pkg.startsWith("com." + normalizedId)
                    || pkg.startsWith("net." + normalizedId)
                    || pkg.startsWith("me." + normalizedId)
                    || pkg.startsWith("top." + normalizedId)
                    || pkg.startsWith("org." + normalizedId);
            })
            .collect(Collectors.toList());
    }

    // ==================== ModInfo 数据类 ====================

    public static class ModInfo {
        private final ModContainer container;
        private final ModMetadata metadata;

        public ModInfo(ModContainer container) {
            this.container = container;
            this.metadata = container.getMetadata();
        }

        public ModContainer getContainer() { return container; }
        public ModMetadata getMetadata() { return metadata; }
        public String getId() { return metadata.getId(); }
        public String getName() { return metadata.getName(); }
        public String getVersion() { return metadata.getVersion().getFriendlyString(); }
        public String getDescription() { return metadata.getDescription(); }
        public boolean isNested() { return isNestedMod(container); }

        @Override
        public String toString() {
            return getId() + " (" + getVersion() + ") - " + getName();
        }
    }
}
