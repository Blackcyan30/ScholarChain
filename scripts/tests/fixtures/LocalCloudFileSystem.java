package scholarchain.fixture;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.CreateFlag;
import org.apache.hadoop.fs.FSDataInputStream;
import org.apache.hadoop.fs.FSDataOutputStream;
import org.apache.hadoop.fs.FSDataOutputStreamBuilder;
import org.apache.hadoop.fs.FileStatus;
import org.apache.hadoop.fs.FileSystem;
import org.apache.hadoop.fs.Path;
import org.apache.hadoop.fs.permission.FsPermission;
import org.apache.hadoop.util.Progressable;

/** File-backed stand-ins used exclusively by the packaged cloud-shaped sample replay. */
public final class LocalCloudFileSystem extends FileSystem {
    private static final String HEADER = "fs.s3a.create.header";
    private static final String EXCLUSIVE = "fs.option.create.conditional.overwrite";
    // P15-T30: the Spark publication creates objects from up to 64 threads at once; a plain
    // HashMap can drop a put during a resize, which surfaced as a false metadata mismatch.
    private final ConcurrentMap<Path, Map<String, byte[]>> attributes = new ConcurrentHashMap<>();
    private FileSystem files;
    private URI uri;
    private Path directory;
    private Path workingDirectory;

    @Override public void initialize(URI address, Configuration conf) throws IOException {
        super.initialize(address, conf);
        setConf(conf);
        String scheme = address.getScheme();
        String authority = address.getAuthority();
        if (!(scheme.equals("hdfs") && "fixture-hdfs".equals(authority))
                && !(scheme.equals("s3")
                     && ("fixture-curated".equals(authority) || "fixture-graph".equals(authority)))) {
            throw new IOException("unexpected replay filesystem " + address);
        }
        uri = URI.create(scheme + "://" + authority + "/");
        Path root = new Path(conf.get("scholarchain.fixture.directory"));
        directory = new Path(root, scheme.equals("hdfs") ? scheme : scheme + "/" + authority);
        files = FileSystem.getLocal(conf).getRawFileSystem();
        files.mkdirs(directory);
        workingDirectory = new Path(uri);
    }

    @Override public URI getUri() { return uri; }
    @Override public String getScheme() { return uri.getScheme(); }
    @Override public Path getWorkingDirectory() { return workingDirectory; }
    @Override public void setWorkingDirectory(Path path) { workingDirectory = makeQualified(path); }

    private Path local(Path path) {
        Path qualified = makeQualified(path);
        checkPath(qualified);
        String key = qualified.toUri().normalize().getPath();
        if (!key.startsWith("/") || key.equals("/..") || key.startsWith("/../")) {
            throw new IllegalArgumentException("invalid replay path " + path);
        }
        return key.equals("/") ? directory : new Path(directory, key.substring(1));
    }

    private FileStatus remote(FileStatus source) throws IOException {
        FileStatus result = new FileStatus(source);
        String relative = source.getPath().toUri().getPath()
                .substring(directory.toUri().getPath().length());
        result.setPath(new Path(uri.getScheme(), uri.getAuthority(),
                                relative.isEmpty() ? "/" : relative));
        return result;
    }

    @Override public FSDataInputStream open(Path path, int buffer) throws IOException {
        return files.open(local(path), buffer);
    }

    @Override public FSDataOutputStream create(Path path, FsPermission permission, boolean overwrite,
            int buffer, short replicas, long blockSize, Progressable progress) throws IOException {
        return files.create(local(path), permission, overwrite, buffer, replicas, blockSize, progress);
    }

    @Override public FSDataOutputStream append(Path path, int buffer, Progressable progress)
            throws IOException { return files.append(local(path), buffer, progress); }
    @Override public boolean rename(Path from, Path to) throws IOException {
        return files.rename(local(from), local(to));
    }
    @Override public boolean delete(Path path, boolean recursive) throws IOException {
        return files.delete(local(path), recursive);
    }
    @Override public boolean mkdirs(Path path, FsPermission permission) throws IOException {
        return files.mkdirs(local(path), permission);
    }
    @Override public FileStatus getFileStatus(Path path) throws IOException {
        return remote(files.getFileStatus(local(path)));
    }
    @Override public FileStatus[] listStatus(Path path) throws IOException {
        FileStatus[] values = files.listStatus(local(path));
        for (int i = 0; i < values.length; i++) values[i] = remote(values[i]);
        return values;
    }

    @Override public boolean hasPathCapability(Path path, String capability) {
        return getScheme().equals("s3") && (capability.equals(HEADER) || capability.equals(EXCLUSIVE));
    }

    @Override public Map<String, byte[]> getXAttrs(Path path) {
        return attributes.getOrDefault(local(path), Map.of());
    }

    @Override public FSDataOutputStreamBuilder<?, ?> createFile(Path path) {
        return new Builder(path);
    }

    private final class Builder extends FSDataOutputStreamBuilder<FSDataOutputStream, Builder> {
        private final Path path;

        private Builder(Path path) {
            super(LocalCloudFileSystem.this, path);
            this.path = path;
        }

        @Override public Builder getThisBuilder() { return this; }

        @Override public FSDataOutputStream build() throws IOException {
            if (!getMandatoryKeys().contains(EXCLUSIVE) || !getOptions().getBoolean(EXCLUSIVE, false)
                    || getFlags().contains(CreateFlag.OVERWRITE)) {
                throw new IOException("missing create-only request for " + path);
            }
            Map<String, byte[]> headers = new HashMap<>();
            for (Map.Entry<String, String> option : getOptions()) {
                if (option.getKey().startsWith(HEADER + ".")) {
                    String name = "header." + option.getKey().substring(HEADER.length() + 1);
                    headers.put(name, option.getValue().getBytes(StandardCharsets.UTF_8));
                }
            }
            FSDataOutputStream output = LocalCloudFileSystem.this.create(path, false);
            // The create-only call above succeeded, so this path is new; publish an immutable copy.
            attributes.put(local(path), Map.copyOf(headers));
            return output;
        }
    }
}
