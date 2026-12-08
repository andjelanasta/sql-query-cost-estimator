package costestimator.catalog;

/** Thrown when the statistics file is valid JSON but describes an impossible database. */
public class StatisticsException extends RuntimeException {
    public StatisticsException(String message) {
        super(message);
    }
}
