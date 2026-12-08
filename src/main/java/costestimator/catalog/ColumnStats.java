package costestimator.catalog;

/**
 * Statistics for a single column.
 *
 * @param name     column name (lower case)
 * @param type     data type
 * @param distinct number of distinct values, V(A, r)
 * @param min      smallest value, or {@code null} if unknown (numeric columns only)
 * @param max      largest value, or {@code null} if unknown (numeric columns only)
 */
public record ColumnStats(String name, ColumnType type, long distinct, Double min, Double max) {

    public boolean hasRange() {
        return min != null && max != null && max > min;
    }
}
