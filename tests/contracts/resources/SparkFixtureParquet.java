import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.apache.hadoop.conf.Configuration;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.util.HadoopInputFile;
import org.apache.parquet.schema.GroupType;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName;
import org.apache.parquet.schema.Type;

import static org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.BINARY;
import static org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.INT32;
import static org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName.INT64;
import static org.apache.parquet.schema.Type.Repetition.OPTIONAL;
import static org.apache.parquet.schema.Type.Repetition.REPEATED;
import static org.apache.parquet.schema.Type.Repetition.REQUIRED;

/** Reads physical Parquet metadata without starting a Spark session. */
class SparkFixtureParquet {
    private static final Map<String, Map<String, String>> CONTRACTS = Map.of(
        "community-memberships", Map.of("communityId", "text", "researcherId", "text"),
        "community-sizes", Map.of("communityId", "text", "memberCount", "long"),
        "cross-community-edges", Map.of(
            "communityA", "text", "communityB", "text", "coauthorEdgeIds", "list"),
        "path-evidence", Map.of(
            "evidenceId", "text", "researcherIds", "list", "coauthorEdgeIds", "list",
            "sourceUri", "text"),
        "semantic-documents", Map.of(
            "documentId", "text", "documentType", "text", "entityId", "text",
            "sourceVersion", "text", "ordinal", "optional-int", "textHash", "text",
            "textS3Uri", "text", "sourcePointers", "list"),
        "load-manifests", Map.of(
            "runId", "text", "destination", "text", "artifactUri", "text",
            "contentHash", "text", "recordCount", "long", "sourcePointers", "list")
    );

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: SparkFixtureParquet <Spark run/window>");
        }
        var root = Path.of(args[0]).toRealPath();
        var conf = new Configuration(false);
        try (var files = Files.walk(root.resolve("parquet"))) {
            for (var file : files.filter(p -> p.toString().endsWith(".parquet")).sorted().toList()) {
                var hadoopPath = new org.apache.hadoop.fs.Path(file.toUri());
                try (var reader = ParquetFileReader.open(HadoopInputFile.fromPath(hadoopPath, conf))) {
                    checkSchema(file, reader.getFileMetaData().getSchema());
                    System.out.println(root.relativize(file) + "\t" + reader.getRecordCount());
                }
            }
        }
    }

    private static void checkSchema(Path file, GroupType schema) {
        try {
            text(schema.getType("recordType"), REQUIRED);
            primitive(schema.getType("schemaVersion"), REQUIRED, INT32, null);
            var table = file.getParent().getFileName().toString();
            var contract = CONTRACTS.get(table);
            if (contract == null) {
                return;
            }
            var provenance = schema.getType("provenance").asGroupType();
            require(provenance.isRepetition(REQUIRED), provenance);
            text(provenance.getType("sourceType"), REQUIRED);
            text(provenance.getType("runId"), REQUIRED);
            requiredTextList(provenance.getType("sourceRecordIds"));
            for (var name : Set.of("snapshotId", "policyVersion", "promptVersion")) {
                text(provenance.getType(name), OPTIONAL);
            }
            for (var field : contract.entrySet()) {
                var type = schema.getType(field.getKey());
                switch (field.getValue()) {
                    case "text" -> text(type, REQUIRED);
                    case "list" -> requiredTextList(type);
                    case "long" -> primitive(type, REQUIRED, INT64, null);
                    case "optional-int" -> primitive(type, OPTIONAL, INT32, null);
                    default -> throw new AssertionError(field);
                }
            }
            if (!table.equals("load-manifests")) {
                primitive(schema.getType("windowStartYear"), REQUIRED, INT32, null);
                primitive(schema.getType("windowEndYear"), REQUIRED, INT32, null);
            }
        } catch (RuntimeException | AssertionError failure) {
            throw new AssertionError(file + ": " + failure.getMessage(), failure);
        }
    }

    private static void requiredTextList(Type type) {
        var list = type.asGroupType();
        require(list.isRepetition(REQUIRED) && list.getFieldCount() == 1
            && LogicalTypeAnnotation.listType().equals(list.getLogicalTypeAnnotation()), type);
        var items = list.getType(0).asGroupType();
        require(items.isRepetition(REPEATED) && items.getFieldCount() == 1, items);
        text(items.getType(0), REQUIRED);
    }

    private static void text(Type type, Type.Repetition repetition) {
        primitive(type, repetition, BINARY, LogicalTypeAnnotation.stringType());
    }

    private static void primitive(Type type, Type.Repetition repetition,
                                  PrimitiveTypeName name, LogicalTypeAnnotation annotation) {
        require(type.isRepetition(repetition) && type.isPrimitive()
            && type.asPrimitiveType().getPrimitiveTypeName() == name
            && java.util.Objects.equals(type.getLogicalTypeAnnotation(), annotation), type);
    }

    private static void require(boolean condition, Type type) {
        if (!condition) {
            throw new AssertionError("unexpected physical field: " + type);
        }
    }
}
