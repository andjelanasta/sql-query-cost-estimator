package costestimator.semantic;

/** The query is syntactically correct but refers to something that does not exist or makes no sense. */
public class SemanticException extends RuntimeException {
    public SemanticException(String message) {
        super("Semantic error: " + message);
    }
}
