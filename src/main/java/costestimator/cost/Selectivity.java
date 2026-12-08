package costestimator.cost;

import costestimator.catalog.ColumnStats;
import costestimator.sql.Ast.CompOp;
import costestimator.sql.Ast.Literal;

/**
 * Estimates the fraction of records that satisfy a condition.
 * <ul>
 *   <li>{@code A = v}: 1 / V(A)</li>
 *   <li>{@code A <> v}: 1 − 1 / V(A)</li>
 *   <li>{@code A < v}, {@code A <= v}: (v − min) / (max − min)</li>
 *   <li>{@code A > v}, {@code A >= v}: (max − v) / (max − min)</li>
 *   <li>a range on text, or without min/max statistics: 1/2</li>
 * </ul>
 * Conditions combined with AND are assumed to be independent, so their selectivities multiply.
 */
public final class Selectivity {

    public static final double UNKNOWN_RANGE = 0.5;

    private Selectivity() {
    }

    public static double of(CompOp op, Literal value, ColumnStats stats, long distinct) {
        long v = Math.max(1, distinct);
        switch (op) {
            case EQ:
                if (!value.isString() && stats.hasRange()
                        && (value.asNumber() < stats.min() || value.asNumber() > stats.max())) {
                    return 0;
                }
                return 1.0 / v;
            case NE:
                return 1.0 - 1.0 / v;
            default:
                return range(op, value, stats);
        }
    }

    private static double range(CompOp op, Literal value, ColumnStats stats) {
        if (value.isString() || !stats.hasRange()) {
            return UNKNOWN_RANGE;
        }
        double x = value.asNumber();
        double min = stats.min();
        double max = stats.max();
        double fraction;
        if (op == CompOp.LT || op == CompOp.LE) {
            fraction = (x - min) / (max - min);
        } else {
            fraction = (max - x) / (max - min);
        }
        return Math.max(0, Math.min(1, fraction));
    }

    /** Selectivity of a comparison between two columns. */
    public static double ofColumns(CompOp op, long distinctA, long distinctB) {
        long v = Math.max(1, Math.max(distinctA, distinctB));
        switch (op) {
            case EQ:
                return 1.0 / v;
            case NE:
                return 1.0 - 1.0 / v;
            default:
                return UNKNOWN_RANGE;
        }
    }

    /** Number of matching records: ⌈n · s⌉, but at least one when some records match. */
    public static long matching(long records, double selectivity) {
        if (records == 0 || selectivity <= 0) {
            return 0;
        }
        return Math.max(1, (long) Math.ceil(records * selectivity - 1e-9));
    }
}
