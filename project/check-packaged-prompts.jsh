// From the repository root, use the pinned JDK to check a thin or assembled jar:
// jshell -q -R-Dscholarchain.test.jar=/path/to/artifact.jar \
//     project/check-packaged-prompts.jsh
// Add -R-Dscholarchain.test.semanticOnly=true for a legacy jar with only the schema.
// Add -R-Dscholarchain.test.servicesAssembly=true for the assembled services jar.
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;

int checkPackagedPrompts() {
    var jarPath = System.getProperty("scholarchain.test.jar");
    if (jarPath == null) {
        System.err.println("Set -R-Dscholarchain.test.jar to the jar to inspect");
        return 1;
    }
    var semanticSchema = "prompts/schemas/semantic-context-v1.json";
    var expected = Boolean.getBoolean("scholarchain.test.semanticOnly")
        ? List.of(semanticSchema)
        : List.of("prompts/runtime/answer-synthesis-v1.txt",
                  "prompts/schemas/answer-claims-v1.json", semanticSchema);
    var jar = Path.of(jarPath);
    var root = Path.of("").toAbsolutePath();
    try (var archive = new ZipFile(jar.toFile());
         var loader = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null)) {
        for (var path : expected) {
            var source = root.resolve(path);
            if (!Files.isRegularFile(source)) {
                throw new IOException("Missing canonical source: " + path);
            }
            try (var stream = loader.getResourceAsStream(path)) {
                if (stream == null) {
                    throw new IOException("Missing classpath resource: " + path);
                }
                var canonical = Files.readAllBytes(source);
                if (!Arrays.equals(stream.readAllBytes(), canonical)) {
                    throw new IOException("Bytes differ from canonical source: " + path);
                }
            }
        }
        var packaged = archive.stream()
            .filter(entry -> !entry.isDirectory())
            .map(entry -> entry.getName())
            .filter(name -> name.startsWith("prompts/"))
            .sorted().toList();
        if (!packaged.equals(expected.stream().sorted().toList())) {
            throw new IOException("Unexpected prompt entries: " + packaged);
        }
        if (Boolean.getBoolean("scholarchain.test.servicesAssembly")) {
            var expectedNettyModules = Set.of(
                "netty-buffer", "netty-codec", "netty-codec-http", "netty-codec-http2",
                "netty-common", "netty-handler", "netty-resolver", "netty-transport",
                "netty-transport-classes-epoll", "netty-transport-native-unix-common");
            var version = loader.loadClass("io.netty.util.Version");
            var identify = version.getMethod("identify", ClassLoader.class);
            var modules = (Map<?, ?>) identify.invoke(null, loader);
            if (!modules.keySet().containsAll(expectedNettyModules)) {
                throw new IOException("Incomplete Netty version metadata: " + modules.keySet());
            }
            System.out.printf("Verified Netty version metadata for %d modules%n", modules.size());
        }
        System.out.printf("Verified %d exact-byte prompt resources%n", expected.size());
        return 0;
    } catch (IOException | ReflectiveOperationException error) {
        System.err.println(error.getMessage());
        return 1;
    }
}

/exit checkPackagedPrompts()
