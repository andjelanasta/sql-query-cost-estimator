package costestimator.catalog;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Statistics for one table: n(r), b(r), column statistics, indexes and physical order.
 */
public final class TableStats {

    private final String name;
    private final long records;
    private final long blocks;
    private final String sortedOn;
    private final Map<String, ColumnStats> columns;
    private final List<IndexInfo> indexes;

    public TableStats(String name, long records, long blocks, String sortedOn,
                      Map<String, ColumnStats> columns, List<IndexInfo> indexes) {
        this.name = name;
        this.records = records;
        this.blocks = blocks;
        this.sortedOn = sortedOn;
        this.columns = Collections.unmodifiableMap(columns);
        this.indexes = Collections.unmodifiableList(indexes);
    }

    public String name() {
        return name;
    }

    /** n(r): number of records. */
    public long records() {
        return records;
    }

    /** b(r): number of blocks. */
    public long blocks() {
        return blocks;
    }

    /** f(r): records per block (blocking factor). */
    public long recordsPerBlock() {
        if (blocks == 0) {
            return 1;
        }
        return Math.max(1, (long) Math.ceil((double) records / blocks));
    }

    /** Column the file is physically sorted on, or {@code null}. */
    public String sortedOn() {
        return sortedOn;
    }

    public Map<String, ColumnStats> columns() {
        return columns;
    }

    public Optional<ColumnStats> column(String columnName) {
        return Optional.ofNullable(columns.get(columnName));
    }

    public List<IndexInfo> indexes() {
        return indexes;
    }

    /** A column is a key if every record has a different value. */
    public boolean isKey(String columnName) {
        ColumnStats c = columns.get(columnName);
        return c != null && c.distinct() >= records;
    }
}
