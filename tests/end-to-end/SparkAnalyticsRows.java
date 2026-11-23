import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.StringJoiner;
import org.apache.hadoop.conf.Configuration;
import org.apache.parquet.example.data.Group;
import org.apache.parquet.hadoop.ParquetReader;
import org.apache.parquet.hadoop.example.GroupReadSupport;
import org.apache.parquet.schema.LogicalTypeAnnotation;

/** Reads the bounded fixture's physical Parquet rows without a Spark session. */
class SparkAnalyticsRows {
    public static void main(String[] args) throws Exception {
        var parquet = Path.of(args[0]).toRealPath().resolve("parquet");
        for (var table : java.util.Arrays.copyOfRange(args, 1, args.length)) {
            try (var parts = Files.list(parquet.resolve(table))) {
                for (var part : parts.filter(p -> p.toString().endsWith(".parquet"))
                        .sorted().toList()) {
                    var file = new org.apache.hadoop.fs.Path(part.toUri());
                    try (var reader = ParquetReader.builder(new GroupReadSupport(), file)
                            .withConf(new Configuration(false)).build()) {
                        Group row;
                        while ((row = reader.read()) != null) {
                            var output = new StringJoiner("\t");
                            output.add(table);
                            writeFields(row, "", output);
                            System.out.println(output);
                        }
                    }
                }
            }
        }
    }

    private static void writeFields(Group row, String prefix, StringJoiner output) {
        var fields = row.getType().getFields();
        for (int i = 0; i < fields.size(); i++) {
            writeValue(row, i, 0, prefix + fields.get(i).getName(), output);
        }
    }

    private static void writeValue(Group row, int field, int index, String name,
                                   StringJoiner output) {
        var type = row.getType().getType(field);
        if (row.getFieldRepetitionCount(field) <= index) {
            output.add(name + ":null:");
        } else if (LogicalTypeAnnotation.listType().equals(type.getLogicalTypeAnnotation())) {
            var list = row.getGroup(field, index);
            int size = list.getFieldRepetitionCount(0);
            output.add(name + ":list:" + size);
            for (int i = 0; i < size; i++) {
                writeValue(list.getGroup(0, i), 0, 0, name + "." + i, output);
            }
        } else if (type.isPrimitive()) {
            var kind = type.asPrimitiveType().getPrimitiveTypeName();
            String value = switch (kind) {
                case BINARY -> Base64.getEncoder().encodeToString(row.getBinary(field, index)
                    .getBytes());
                case INT32 -> Integer.toString(row.getInteger(field, index));
                case INT64 -> Long.toString(row.getLong(field, index));
                case DOUBLE -> Double.toString(row.getDouble(field, index));
                case BOOLEAN -> Boolean.toString(row.getBoolean(field, index));
                default -> throw new AssertionError("Unexpected kind " + kind + " for " + name);
            };
            output.add(name + ":" + kind + ":" + value);
        } else {
            output.add(name + ":struct:");
            writeFields(row.getGroup(field, index), name + ".", output);
        }
    }
}
