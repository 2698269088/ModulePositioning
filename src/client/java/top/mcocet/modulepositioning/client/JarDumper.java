package top.mcocet.modulepositioning.client;

import net.fabricmc.loader.api.ModContainer;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.stream.Stream;

/**
 * JAR 转储工具
 * 将运行中的模组打包成 JAR 文件
 */
public class JarDumper {

    /**
     * 将模组内容转储为 JAR 文件
     */
    public static void dumpModJar(ModContainer mod, Path destJar) throws IOException {
        java.net.URI uri = java.net.URI.create("jar:" + destJar.toUri());
        try (FileSystem jarFs = FileSystems.newFileSystem(uri, Collections.singletonMap("create", "true"))) {
            Path jarRoot = jarFs.getPath("/");

            for (Path root : mod.getRootPaths()) {
                if (Files.exists(root)) {
                    copyDirectoryToJar(root, jarRoot);
                }
            }
        }
    }

    private static void copyDirectoryToJar(Path source, Path jarRoot) throws IOException {
        try (Stream<Path> stream = Files.walk(source)) {
            for (Path path : (Iterable<Path>) stream::iterator) {
                Path relative = source.relativize(path);
                Path dest = jarRoot.resolve(relative.toString());
                if (Files.isDirectory(path)) {
                    if (!Files.exists(dest)) {
                        Files.createDirectories(dest);
                    }
                } else {
                    Files.copy(path, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
