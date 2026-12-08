package costestimator.cost;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Estimated size of a relation (a base table or an intermediate result):
 * number of records, number of blocks, records per block, distinct values per column,
 * and the columns the relation is known to be sorted on.
 */
public final class RelationEstimate {

    private final long records;
    private final long blocks;
    private final long recordsPerBlock;
    private final Map<String, Long> distinct;
    private final Set<String> sortedOn;

    public RelationEstimate(long records, long recordsPerBlock, Map<String, Long> distinct, Set<String> sortedOn) {
        this.records = Math.max(0, records);
        this.recordsPerBlock = Math.max(1, recordsPerBlock);
        this.blocks = CostModel.ceilDiv(this.records, this.recordsPerBlock);
        Map<String, Long> capped = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : distinct.entrySet()) {
            // a relation can never have more distinct values than records
            capped.put(e.getKey(), Math.max(this.records == 0 ? 0 : 1, Math.min(e.getValue(), this.records)));
        }
        this.distinct = Collections.unmodifiableMap(capped);
        this.sortedOn = Collections.unmodifiableSet(new LinkedHashSet<>(sortedOn));
    }

    /** Estimate for a stored table whose block count is known exactly. */
    public static RelationEstimate ofTable(long records, long blocks, long recordsPerBlock,
                                           Map<String, Long> distinct, Set<String> sortedOn) {
        RelationEstimate e = new RelationEstimate(records, recordsPerBlock, distinct, sortedOn);
        return e.withBlocks(blocks);
    }

    private RelationEstimate(RelationEstimate other, long blocks) {
        this.records = other.records;
        this.recordsPerBlock = other.recordsPerBlock;
        this.distinct = other.distinct;
        this.sortedOn = other.sortedOn;
        this.blocks = blocks;
    }

    private RelationEstimate withBlocks(long exactBlocks) {
        return new RelationEstimate(this, exactBlocks);
    }

    /** n: estimated number of records. */
    public long records() {
        return records;
    }

    /** b: estimated number of blocks. */
    public long blocks() {
        return blocks;
    }

    /** f: records per block. */
    public long recordsPerBlock() {
        return recordsPerBlock;
    }

    /** V(A): estimated number of distinct values of a qualified column such as {@code s.id}. */
    public long distinct(String qualifiedColumn) {
        Long v = distinct.get(qualifiedColumn);
        return v == null ? Math.max(1, records) : Math.max(1, v);
    }

    public Map<String, Long> distinctValues() {
        return distinct;
    }

    /** Qualified columns this relation is sorted on (equivalent after an equi-join). */
    public Set<String> sortedOn() {
        return sortedOn;
    }

    public boolean isSortedOn(String qualifiedColumn) {
        return sortedOn.contains(qualifiedColumn);
    }
}
