package costestimator.catalog;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;

/**
 * Everything the optimizer knows about the database: table statistics and the number
 * of buffer blocks (M) available in main memory.
 */
public final class Catalog {

    private final Map<String, TableStats> tables;
    private final int bufferBlocks;

    public Catalog(Map<String, TableStats> tables, int bufferBlocks) {
        this.tables = Collections.unmodifiableMap(tables);
        this.bufferBlocks = bufferBlocks;
    }

    public Optional<TableStats> table(String name) {
        return Optional.ofNullable(tables.get(name.toLowerCase()));
    }

    public Map<String, TableStats> tables() {
        return tables;
    }

    /** M: number of blocks available in the buffer. */
    public int bufferBlocks() {
        return bufferBlocks;
    }
}
