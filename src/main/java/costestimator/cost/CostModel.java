package costestimator.cost;

import costestimator.catalog.IndexInfo;

/**
 * Cost formulas, measured in block transfers.
 * <p>
 * Conventions:
 * <ul>
 *   <li>b = blocks, n = records, f = records per block, M = buffer blocks,
 *       h = height of a B+ tree, sc = number of matching records.</li>
 *   <li>Writing the final result is not counted (it is the same for every plan).</li>
 *   <li>Intermediate results are pipelined: the cost of producing an input is counted once,
 *       in the operator that produces it.</li>
 * </ul>
 * The formulas follow Silberschatz, Korth, Sudarshan: <i>Database System Concepts</i>,
 * chapter "Query Processing", restricted to block transfers.
 */
public final class CostModel {

    private CostModel() {
    }

    // ---- selection ------------------------------------------------------------------

    /** A1: read every block of the file. */
    public static Formula linearScan(long b) {
        return new Formula(b, "b = " + b);
    }

    /** A1 on a key attribute: on average half of the file is read before the record is found. */
    public static Formula linearScanKey(long b) {
        long cost = ceilDiv(b, 2);
        return new Formula(cost, "⌈b / 2⌉ = ⌈" + b + " / 2⌉ = " + cost + "  (equality on a key, scan stops at the match)");
    }

    /** A2: binary search on a file sorted on the attribute, then read the matching blocks. */
    public static Formula binarySearch(long b, long matchingBlocks) {
        long search = log2Ceil(b);
        long cost = search + Math.max(0, matchingBlocks - 1);
        return new Formula(cost, "⌈log₂ b⌉ + ⌈sc / f⌉ − 1 = " + search + " + " + matchingBlocks + " − 1 = " + cost);
    }

    /** Range A &lt; v on a sorted file: read from the start of the file until the first non-matching record. */
    public static Formula sortedPrefixScan(long matchingBlocks) {
        return new Formula(matchingBlocks, "⌈sc / f⌉ = " + matchingBlocks + "  (read from the start of the sorted file)");
    }

    /**
     * A3–A6: lookup through an index. The cost is the index traversal plus the blocks that hold
     * the matching records: consecutive blocks for a clustering index, one block per record
     * for a secondary index.
     */
    public static Formula indexLookup(IndexInfo index, long matchingRecords, long recordsPerBlock, boolean key) {
        String traversalText;
        long traversal;
        if (index.kind() == IndexInfo.Kind.BTREE) {
            traversal = index.height();
            traversalText = "h";
        } else {
            traversal = 1;
            traversalText = "1 (hash bucket)";
        }
        if (key) {
            long cost = traversal + 1;
            return new Formula(cost, traversalText + " + 1 = " + traversal + " + 1 = " + cost + "  (key: one record)");
        }
        if (index.clustering()) {
            long blocks = Math.max(matchingRecords == 0 ? 0 : 1, ceilDiv(matchingRecords, recordsPerBlock));
            long cost = traversal + blocks;
            return new Formula(cost, traversalText + " + ⌈sc / f⌉ = " + traversal + " + ⌈" + matchingRecords + " / "
                    + recordsPerBlock + "⌉ = " + cost);
        }
        long cost = traversal + matchingRecords;
        return new Formula(cost, traversalText + " + sc = " + traversal + " + " + matchingRecords + " = " + cost
                + "  (secondary index: one block per record)");
    }

    // ---- sorting --------------------------------------------------------------------

    /**
     * Extra cost of sorting a relation with external merge sort when its input is pipelined
     * (the input itself is already paid for). Creating runs writes b blocks; each of the
     * ⌈log_{M−1}(b / M)⌉ merge passes reads and writes b blocks, and the last pass is pipelined
     * into the next operator, so the extra cost is 2·b·passes.
     */
    public static Formula externalSort(long b, int m) {
        if (b <= m) {
            return new Formula(0, "b = " + b + " ≤ M = " + m + ", sorted in memory, no extra transfers");
        }
        long runs = ceilDiv(b, m);
        long passes = logCeil(runs, m - 1);
        long cost = 2 * b * passes;
        return new Formula(cost, "2 · b · ⌈log_{M−1}(b / M)⌉ = 2 · " + b + " · ⌈log_" + (m - 1) + "(" + runs + ")⌉ = 2 · "
                + b + " · " + passes + " = " + cost);
    }

    // ---- joins ----------------------------------------------------------------------

    /** Hash join partitioning passes: ⌈log_{M−1}(b_build) − 1⌉, at least one. */
    public static long hashJoinPasses(long buildBlocks, int m) {
        double passes = Math.log(buildBlocks) / Math.log(m - 1) - 1;
        return Math.max(1, (long) Math.ceil(passes - 1e-9));
    }

    // ---- arithmetic helpers ---------------------------------------------------------

    public static long ceilDiv(long a, long b) {
        if (b <= 0) {
            throw new IllegalArgumentException("division by " + b);
        }
        return a <= 0 ? 0 : (a + b - 1) / b;
    }

    /** ⌈log₂ x⌉, with ⌈log₂ 1⌉ = 1 so that reading a one-block file costs one transfer. */
    public static long log2Ceil(long x) {
        if (x <= 1) {
            return 1;
        }
        return 64 - Long.numberOfLeadingZeros(x - 1);
    }

    /** ⌈log_base x⌉ for x ≥ 1, computed with integers to avoid rounding errors. */
    public static long logCeil(long x, long base) {
        if (x <= 1) {
            return 0;
        }
        long passes = 0;
        long reach = 1;
        while (reach < x) {
            reach = Math.multiplyExact(reach, base);
            passes++;
        }
        return passes;
    }
}
