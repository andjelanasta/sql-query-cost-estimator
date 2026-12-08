package costestimator.sql;

import costestimator.sql.Ast.ColumnRef;
import costestimator.sql.Ast.Comparison;
import costestimator.sql.Ast.CompOp;
import costestimator.sql.Ast.Condition;
import costestimator.sql.Ast.Literal;
import costestimator.sql.Ast.Operand;
import costestimator.sql.Ast.OrderBy;
import costestimator.sql.Ast.Query;
import costestimator.sql.Ast.SelectItem;
import costestimator.sql.Ast.TableRef;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Recursive-descent parser for the supported subset of SQL:
 *
 * <pre>
 * query      ::= SELECT selectList FROM fromList [WHERE conjunction] [ORDER BY column [ASC|DESC]] [;]
 * selectList ::= '*' | selectItem {',' selectItem}
 * selectItem ::= column | identifier '.' '*'
 * fromList   ::= tableRef { ',' tableRef | [INNER] JOIN tableRef ON conjunction }
 * tableRef   ::= identifier [[AS] identifier]
 * conjunction::= comparison {AND comparison}
 * comparison ::= operand ('=' | '&lt;&gt;' | '!=' | '&lt;' | '&lt;=' | '&gt;' | '&gt;=') operand
 * operand    ::= column | number | string
 * column     ::= identifier ['.' identifier]
 * </pre>
 */
public final class Parser {

    /** Keywords that are valid SQL but outside the subset this tool estimates. */
    private static final Set<TokenType> UNSUPPORTED = EnumSet.of(
            TokenType.OR, TokenType.NOT, TokenType.GROUP, TokenType.HAVING, TokenType.LEFT,
            TokenType.RIGHT, TokenType.FULL, TokenType.OUTER, TokenType.UNION, TokenType.DISTINCT,
            TokenType.IN, TokenType.LIKE, TokenType.BETWEEN, TokenType.IS, TokenType.LPAREN);

    private final String query;
    private final List<Token> tokens;
    private int current;

    private Parser(String query) {
        this.query = query;
        this.tokens = new Lexer(query).tokenize();
    }

    public static Query parse(String query) {
        return new Parser(query).parseQuery();
    }

    private Query parseQuery() {
        expect(TokenType.SELECT, "Query must start with SELECT");
        List<SelectItem> select = parseSelectList();

        expect(TokenType.FROM, "Expected FROM after the SELECT list");
        List<TableRef> from = new ArrayList<>();
        List<Condition> conditions = new ArrayList<>();
        from.add(parseTableRef());

        while (true) {
            if (match(TokenType.COMMA)) {
                from.add(parseTableRef());
            } else if (check(TokenType.JOIN) || check(TokenType.INNER)) {
                if (match(TokenType.INNER)) {
                    expect(TokenType.JOIN, "Expected JOIN after INNER");
                } else {
                    advance();
                }
                from.add(parseTableRef());
                expect(TokenType.ON, "Expected ON after the joined table");
                for (Comparison c : parseConjunction()) {
                    conditions.add(new Condition(c, from.size(), true));
                }
            } else {
                break;
            }
        }

        if (match(TokenType.WHERE)) {
            for (Comparison c : parseConjunction()) {
                conditions.add(new Condition(c, Integer.MAX_VALUE, false));
            }
        }

        OrderBy orderBy = null;
        if (match(TokenType.ORDER)) {
            expect(TokenType.BY, "Expected BY after ORDER");
            ColumnRef column = parseColumnRef();
            boolean descending = false;
            if (match(TokenType.DESC)) {
                descending = true;
            } else {
                match(TokenType.ASC);
            }
            if (check(TokenType.COMMA)) {
                throw error(peek(), "Sorting by more than one column is not supported");
            }
            orderBy = new OrderBy(column, descending);
        }

        match(TokenType.SEMICOLON);
        if (!check(TokenType.EOF)) {
            throw unexpected(peek(), "end of query");
        }
        return new Query(select, from, conditions, orderBy, query);
    }

    private List<SelectItem> parseSelectList() {
        List<SelectItem> items = new ArrayList<>();
        if (check(TokenType.STAR)) {
            Token star = advance();
            items.add(new SelectItem(null, null, true, star.position()));
            return items;
        }
        do {
            Token first = peek();
            if (first.type() != TokenType.IDENTIFIER) {
                throw unexpected(first, "a column name");
            }
            advance();
            if (match(TokenType.DOT)) {
                if (match(TokenType.STAR)) {
                    items.add(new SelectItem(null, first.text(), true, first.position()));
                    continue;
                }
                Token column = expectIdentifier("a column name after '.'");
                items.add(new SelectItem(new ColumnRef(first.text(), column.text(), first.position()),
                        null, false, first.position()));
            } else {
                items.add(new SelectItem(new ColumnRef(null, first.text(), first.position()),
                        null, false, first.position()));
            }
        } while (match(TokenType.COMMA));
        return items;
    }

    private TableRef parseTableRef() {
        Token table = expectIdentifier("a table name");
        String alias = null;
        if (match(TokenType.AS)) {
            alias = expectIdentifier("an alias after AS").text();
        } else if (check(TokenType.IDENTIFIER)) {
            alias = advance().text();
        }
        return new TableRef(table.text(), alias, table.position());
    }

    private List<Comparison> parseConjunction() {
        List<Comparison> result = new ArrayList<>();
        result.add(parseComparison());
        while (match(TokenType.AND)) {
            result.add(parseComparison());
        }
        if (check(TokenType.OR)) {
            throw error(peek(), "OR is not supported; only conditions joined with AND can be estimated");
        }
        return result;
    }

    private Comparison parseComparison() {
        Operand left = parseOperand();
        Token op = peek();
        if (UNSUPPORTED.contains(op.type())) {
            throw error(op, op.text() + " is not supported in conditions; use =, <>, <, <=, > or >=");
        }
        if (!op.type().isComparison()) {
            throw unexpected(op, "a comparison operator (=, <>, <, <=, >, >=)");
        }
        advance();
        Operand right = parseOperand();
        return new Comparison(left, CompOp.from(op.type()), right, left.position());
    }

    private Operand parseOperand() {
        Token t = peek();
        switch (t.type()) {
            case NUMBER:
                advance();
                return new Literal(Double.parseDouble(t.text()), t.position());
            case STRING:
                advance();
                return new Literal(t.text(), t.position());
            case IDENTIFIER:
                return parseColumnRef();
            default:
                if (UNSUPPORTED.contains(t.type())) {
                    throw error(t, t.text() + " is not supported in this subset of SQL");
                }
                throw unexpected(t, "a column, number or string");
        }
    }

    private ColumnRef parseColumnRef() {
        Token first = expectIdentifier("a column name");
        if (match(TokenType.DOT)) {
            Token column = expectIdentifier("a column name after '.'");
            return new ColumnRef(first.text(), column.text(), first.position());
        }
        return new ColumnRef(null, first.text(), first.position());
    }

    // ---- token helpers ---------------------------------------------------------------

    private Token peek() {
        return tokens.get(current);
    }

    private boolean check(TokenType type) {
        return peek().type() == type;
    }

    private Token advance() {
        Token t = tokens.get(current);
        if (t.type() != TokenType.EOF) {
            current++;
        }
        return t;
    }

    private boolean match(TokenType type) {
        if (check(type)) {
            advance();
            return true;
        }
        return false;
    }

    private Token expect(TokenType type, String message) {
        if (check(type)) {
            return advance();
        }
        Token t = peek();
        if (UNSUPPORTED.contains(t.type())) {
            throw error(t, t.text() + " is not supported in this subset of SQL");
        }
        throw error(t, message + ", but found " + t.display());
    }

    private Token expectIdentifier(String what) {
        Token t = peek();
        if (t.type() == TokenType.IDENTIFIER) {
            return advance();
        }
        if (t.type() != TokenType.EOF && t.type() != TokenType.NUMBER && t.type() != TokenType.STRING
                && Character.isLetter(t.text().isEmpty() ? ' ' : t.text().charAt(0))) {
            throw error(t, "Expected " + what + ", but found the reserved word " + t.text());
        }
        throw unexpected(t, what);
    }

    private SqlSyntaxException unexpected(Token t, String expected) {
        return error(t, "Expected " + expected + ", but found " + t.display());
    }

    private SqlSyntaxException error(Token t, String message) {
        return new SqlSyntaxException(message, query, t.position());
    }
}
