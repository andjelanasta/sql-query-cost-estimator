package costestimator.catalog;

/**
 * An index on one column of a table.
 *
 * @param column     indexed column (lower case)
 * @param kind       B+ tree or hash
 * @param clustering {@code true} for a primary (clustering) index, where the file is stored
 *                   in the order of the search key; {@code false} for a secondary index
 * @param height     height of the B+ tree (number of index blocks read from root to leaf);
 *                   0 for hash indexes
 */
public record IndexInfo(String column, Kind kind, boolean clustering, int height) {

    public enum Kind {
        BTREE("B+ tree"),
        HASH("hash");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public String describe() {
        return (clustering ? "primary " : "secondary ") + kind.label() + " index on " + column;
    }
}
