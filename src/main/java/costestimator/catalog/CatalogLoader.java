package costestimator.catalog;

import costestimator.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a {@link Catalog} from a JSON statistics file and checks that the statistics
 * are consistent (e.g. V(A, r) never exceeds n(r), every index refers to an existing column).
 *
 * <pre>
 * {
 *   "bufferBlocks": 12,
 *   "tables": [
 *     {
 *       "name": "student",
 *       "records": 10000,
 *       "blocks": 500,
 *       "sortedOn": "id",
 *       "columns": [
 *         { "name": "id", "type": "int", "distinct": 10000, "min": 1, "max": 10000 }
 *       ],
 *       "indexes": [
 *         { "column": "id", "type": "btree", "clustering": true, "height": 3 }
 *       ]
 *     }
 *   ]
 * }
 * </pre>
 */
public final class CatalogLoader {

    private CatalogLoader() {
    }

    public static Catalog load(Path path) throws IOException {
        String text = Files.readString(path, StandardCharsets.UTF_8);
        return fromJson(text);
    }

    public static Catalog fromJson(String jsonText) {
        Object root = Json.parse(jsonText);
        Map<String, Object> obj = asObject(root, "root");

        int buffer = (int) requireLong(obj, "bufferBlocks", "root");
        if (buffer < 3) {
            throw new StatisticsException("bufferBlocks must be at least 3 "
                    + "(one block for each input and one for the output)");
        }

        List<Object> tableList = asArray(obj.get("tables"), "tables");
        Map<String, TableStats> tables = new LinkedHashMap<>();
        for (Object t : tableList) {
            TableStats table = readTable(asObject(t, "table"));
            if (tables.put(table.name(), table) != null) {
                throw new StatisticsException("Table '" + table.name() + "' is defined twice");
            }
        }
        if (tables.isEmpty()) {
            throw new StatisticsException("The statistics file does not define any tables");
        }
        return new Catalog(tables, buffer);
    }

    private static TableStats readTable(Map<String, Object> obj) {
        String name = requireString(obj, "name", "table").toLowerCase();
        String ctx = "table '" + name + "'";
        long records = requireLong(obj, "records", ctx);
        long blocks = requireLong(obj, "blocks", ctx);
        if (records < 0 || blocks < 0) {
            throw new StatisticsException(ctx + ": records and blocks must not be negative");
        }
        if (records > 0 && blocks == 0) {
            throw new StatisticsException(ctx + ": a table with records must occupy at least one block");
        }
        if (blocks > records && records > 0) {
            throw new StatisticsException(ctx + ": blocks (" + blocks + ") cannot exceed records ("
                    + records + ")");
        }

        Map<String, ColumnStats> columns = new LinkedHashMap<>();
        for (Object c : asArray(obj.get("columns"), ctx + ".columns")) {
            ColumnStats column = readColumn(asObject(c, ctx + " column"), ctx, records);
            if (columns.put(column.name(), column) != null) {
                throw new StatisticsException(ctx + ": column '" + column.name() + "' is defined twice");
            }
        }
        if (columns.isEmpty()) {
            throw new StatisticsException(ctx + " has no columns");
        }

        String sortedOn = null;
        if (obj.get("sortedOn") != null) {
            sortedOn = requireString(obj, "sortedOn", ctx).toLowerCase();
            if (!columns.containsKey(sortedOn)) {
                throw new StatisticsException(ctx + ": sortedOn refers to unknown column '" + sortedOn + "'");
            }
        }

        List<IndexInfo> indexes = new ArrayList<>();
        if (obj.get("indexes") != null) {
            for (Object i : asArray(obj.get("indexes"), ctx + ".indexes")) {
                indexes.add(readIndex(asObject(i, ctx + " index"), ctx, columns.keySet()));
            }
        }

        for (IndexInfo index : indexes) {
            if (index.clustering()) {
                if (sortedOn == null) {
                    sortedOn = index.column();
                } else if (!sortedOn.equals(index.column())) {
                    throw new StatisticsException(ctx + ": a clustering index on '" + index.column()
                            + "' requires the file to be sorted on that column, but sortedOn is '"
                            + sortedOn + "'");
                }
            }
        }
        long clustering = indexes.stream().filter(IndexInfo::clustering).map(IndexInfo::column).distinct().count();
        if (clustering > 1) {
            throw new StatisticsException(ctx + ": a table can have only one clustering index");
        }

        return new TableStats(name, records, blocks, sortedOn, columns, indexes);
    }

    private static ColumnStats readColumn(Map<String, Object> obj, String tableCtx, long records) {
        String name = requireString(obj, "name", tableCtx + " column").toLowerCase();
        String ctx = tableCtx + ", column '" + name + "'";
        ColumnType type;
        try {
            type = ColumnType.fromJson(requireString(obj, "type", ctx));
        } catch (IllegalArgumentException ex) {
            throw new StatisticsException(ctx + ": " + ex.getMessage());
        }
        long distinct = requireLong(obj, "distinct", ctx);
        if (distinct < 0 || (records > 0 && distinct < 1)) {
            throw new StatisticsException(ctx + ": distinct must be at least 1");
        }
        if (distinct > records) {
            throw new StatisticsException(ctx + ": distinct (" + distinct
                    + ") cannot exceed the number of records (" + records + ")");
        }
        Double min = optionalDouble(obj, "min", ctx);
        Double max = optionalDouble(obj, "max", ctx);
        if ((min != null || max != null) && !type.isNumeric()) {
            throw new StatisticsException(ctx + ": min/max are only supported for numeric columns");
        }
        if (min != null && max != null && min > max) {
            throw new StatisticsException(ctx + ": min is greater than max");
        }
        return new ColumnStats(name, type, distinct, min, max);
    }

    private static IndexInfo readIndex(Map<String, Object> obj, String tableCtx, java.util.Set<String> columns) {
        String column = requireString(obj, "column", tableCtx + " index").toLowerCase();
        String ctx = tableCtx + ", index on '" + column + "'";
        if (!columns.contains(column)) {
            throw new StatisticsException(ctx + ": unknown column");
        }
        String type = requireString(obj, "type", ctx).toLowerCase();
        IndexInfo.Kind kind;
        switch (type) {
            case "btree":
            case "b+tree":
            case "b+":
                kind = IndexInfo.Kind.BTREE;
                break;
            case "hash":
                kind = IndexInfo.Kind.HASH;
                break;
            default:
                throw new StatisticsException(ctx + ": unknown index type '" + type
                        + "' (expected btree or hash)");
        }
        boolean clustering = Boolean.TRUE.equals(obj.get("clustering"));
        int height = 0;
        if (kind == IndexInfo.Kind.BTREE) {
            height = (int) requireLong(obj, "height", ctx);
            if (height < 1) {
                throw new StatisticsException(ctx + ": height must be at least 1");
            }
        }
        return new IndexInfo(column, kind, clustering, height);
    }

    // ---- small helpers ---------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asObject(Object value, String ctx) {
        if (!(value instanceof Map)) {
            throw new StatisticsException(ctx + ": expected a JSON object");
        }
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asArray(Object value, String ctx) {
        if (!(value instanceof List)) {
            throw new StatisticsException(ctx + ": expected a JSON array");
        }
        return (List<Object>) value;
    }

    private static String requireString(Map<String, Object> obj, String key, String ctx) {
        Object v = obj.get(key);
        if (!(v instanceof String) || ((String) v).isBlank()) {
            throw new StatisticsException(ctx + ": missing or invalid \"" + key + "\" (expected text)");
        }
        return (String) v;
    }

    private static long requireLong(Map<String, Object> obj, String key, String ctx) {
        Object v = obj.get(key);
        if (!(v instanceof Double)) {
            throw new StatisticsException(ctx + ": missing or invalid \"" + key + "\" (expected a number)");
        }
        double d = (Double) v;
        if (d != Math.floor(d)) {
            throw new StatisticsException(ctx + ": \"" + key + "\" must be a whole number");
        }
        return (long) d;
    }

    private static Double optionalDouble(Map<String, Object> obj, String key, String ctx) {
        Object v = obj.get(key);
        if (v == null) {
            return null;
        }
        if (!(v instanceof Double)) {
            throw new StatisticsException(ctx + ": \"" + key + "\" must be a number");
        }
        return (Double) v;
    }
}
