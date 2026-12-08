package costestimator.sql;

/**
 * One token of the query.
 *
 * @param type     token category
 * @param text     the token as it appears in the query (string literals without quotes)
 * @param position offset of the first character in the query text
 */
public record Token(TokenType type, String text, int position) {

    public String display() {
        switch (type) {
            case EOF:
                return "end of query";
            case STRING:
                return "'" + text + "'";
            default:
                return "'" + text + "'";
        }
    }
}
