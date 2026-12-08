package costestimator.cost;

/**
 * A cost in block transfers together with the calculation that produced it,
 * so the output can show <em>why</em> a plan costs what it costs.
 *
 * @param cost        number of block transfers
 * @param explanation the formula with the actual numbers filled in
 */
public record Formula(long cost, String explanation) {
}
