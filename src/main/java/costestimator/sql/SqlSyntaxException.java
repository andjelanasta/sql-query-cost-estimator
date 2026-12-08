package costestimator.sql;

/** A syntax error, reported with the line and column where it was found. */
public class SqlSyntaxException extends RuntimeException {

    private final int line;
    private final int column;

    public SqlSyntaxException(String message, String query, int position) {
        super(message);
        int l = 1;
        int c = 1;
        for (int i = 0; i < position && i < query.length(); i++) {
            if (query.charAt(i) == '\n') {
                l++;
                c = 1;
            } else {
                c++;
            }
        }
        this.line = l;
        this.column = c;
    }

    public int line() {
        return line;
    }

    public int column() {
        return column;
    }

    @Override
    public String getMessage() {
        return "Syntax error at line " + line + ", column " + column + ": " + super.getMessage();
    }
}
