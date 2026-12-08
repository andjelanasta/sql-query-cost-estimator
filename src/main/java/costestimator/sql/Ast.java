package costestimator.sql;

import java.util.List;

/**
 * Abstract syntax tree of a parsed query. The tree only reflects what was written;
 * names are not checked against the schema until semantic analysis.
 */
public final class Ast {

    private Ast() {
    }

    /** Comparison operators supported in WHERE and ON conditions. */
    public enum CompOp {
        EQ("="), NE("<>"), LT("<"), LE("<="), GT(">"), GE(">=");

        private final String symbol;

        CompOp(String symbol) {
            this.symbol = symbol;
        }

        public String symbol() {
            return symbol;
        }

        /** The operator to use when the operands are swapped: a &lt; b  becomes  b &gt; a. */
        public CompOp flip() {
            switch (this) {
                case LT: return GT;
                case LE: return GE;
                case GT: return LT;
                case GE: return LE;
                default: return this;
            }
        }

        public boolean isRange() {
            return this == LT || this == LE || this == GT || this == GE;
        }

        static CompOp from(TokenType type) {
            switch (type) {
                case EQ: return EQ;
                case NE: return NE;
                case LT: return LT;
                case LE: return LE;
                case GT: return GT;
                case GE: return GE;
                default: throw new IllegalArgumentException(type.name());
            }
        }
    }

    /** Either side of a comparison. */
    public sealed interface Operand permits ColumnRef, Literal {
        int position();
    }

    /** A column reference such as {@code s.name} or {@code name}. */
    public record ColumnRef(String qualifier, String column, int position) implements Operand {
        @Override
        public String toString() {
            return qualifier == null ? column : qualifier + "." + column;
        }
    }

    /** A numeric or string constant. */
    public record Literal(Object value, int position) implements Operand {
        public boolean isString() {
            return value instanceof String;
        }

        public double asNumber() {
            return (Double) value;
        }

        @Override
        public String toString() {
            if (value instanceof String) {
                return "'" + value + "'";
            }
            double d = (Double) value;
            return d == Math.rint(d) && Math.abs(d) < 1e15 ? Long.toString((long) d) : Double.toString(d);
        }
    }

    /** {@code left op right}. */
    public record Comparison(Operand left, CompOp op, Operand right, int position) {
        @Override
        public String toString() {
            return left + " " + op.symbol() + " " + right;
        }
    }

    /**
     * A condition together with the number of FROM items that are visible to it.
     * Conditions in {@code ON} may only use tables that appear before (or at) their JOIN;
     * conditions in {@code WHERE} see every table.
     */
    public record Condition(Comparison comparison, int visibleTables, boolean fromOnClause) {
    }

    /** A table in the FROM clause, with its optional alias. */
    public record TableRef(String table, String alias, int position) {
        public String effectiveAlias() {
            return alias != null ? alias : table;
        }
    }

    /** One item of the SELECT list: a column, {@code *} or {@code alias.*}. */
    public record SelectItem(ColumnRef column, String starQualifier, boolean star, int position) {
    }

    public record OrderBy(ColumnRef column, boolean descending) {
    }

    /** The complete query. */
    public record Query(List<SelectItem> select, List<TableRef> from, List<Condition> conditions,
                        OrderBy orderBy, String text) {
    }
}
