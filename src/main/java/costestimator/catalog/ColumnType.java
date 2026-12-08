package costestimator.catalog;

/** Data types supported in the statistics file. */
public enum ColumnType {
    INT,
    FLOAT,
    STRING;

    public boolean isNumeric() {
        return this != STRING;
    }

    public static ColumnType fromJson(String value) {
        switch (value.toLowerCase()) {
            case "int":
            case "integer":
                return INT;
            case "float":
            case "double":
            case "decimal":
                return FLOAT;
            case "string":
            case "varchar":
            case "char":
                return STRING;
            default:
                throw new IllegalArgumentException("Unknown column type '" + value
                        + "' (expected int, float or string)");
        }
    }
}
