package costestimator.json;

/** Thrown when the statistics file is not valid JSON. */
public class JsonException extends RuntimeException {
    public JsonException(String message) {
        super(message);
    }
}
