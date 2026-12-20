package com.neoloom.main;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import com.jinteractive.gui.nodes.Node;

/**
 * GraphScript - a single-class JavaScript-flavoured interpreter for
 * driving the {@link MagicHand} command surface with a higher-level,
 * structured language instead of raw assembly-style commands.
 *
 * <p>It implements a useful subset of JavaScript: numbers, strings,
 * booleans, null/undefined, arrays, objects, variables (var/let/const),
 * arithmetic, comparison and logical operators, ternary expressions,
 * if/else, while, for, for...of, function declarations and expressions
 * (including arrow functions), return/break/continue, try/catch/throw,
 * member and index access, and assignment.</p>
 *
 * <p>On top of that core, GraphScript exposes a library of graph
 * built-ins that wrap MagicHand commands so users can write:</p>
 *
 * <pre>
 *   let n = create("AdditionNode");
 *   goto(n);
 *   let id = getid(n, "a");
 *   setValue(id, 5);
 *
 *   process("connectChain", (nodes) =&gt; {
 *     for (let i = 0; i &lt; nodes.length - 1; i++) {
 *       let a = getid(nodes[i],   "out");
 *       let b = getid(nodes[i+1], "in");
 *       connect(a, b);
 *     }
 *   });
 * </pre>
 */
public class GraphScript {

    // ===========================================================
    // Public API
    // ===========================================================

    private final MagicHand hand;
    private final Environment globals = new Environment(null);
    private final Map<String, Callable> processes = new LinkedHashMap<>();
    private final StringBuilder output = new StringBuilder();
    private final List<Object> log = new ArrayList<>();
    private Object lastResult;

    public GraphScript(MagicHand hand) {
        this.hand = hand;
        installBuiltins();
    }

    /** Execute a script and return the value of its final expression statement. */
    public Object run(String source) {
        try {
            List<Stmt> stmts = new Parser(new Lexer(source).tokenize()).parseProgram();
            Object result = null;
            boolean hadReadOnly = false;
            try {
                if (hand != null && hand.getNodeGraph() != null) {
                    hadReadOnly = hand.getNodeGraph().readOnly;
                    hand.getNodeGraph().readOnly = true;
                }
                for (Stmt s : stmts) {
                    result = exec(s, globals);
                }
            } finally {
                if (hand != null && hand.getNodeGraph() != null) {
                    hand.getNodeGraph().readOnly = hadReadOnly;
                }
            }
            lastResult = result;
            return result;
        } catch (ScriptError e) {
            String msg = "GraphScript error: " + e.getMessage()
                    + (e.line > 0 ? " (line " + e.line + ")" : "");
            output.append(msg).append('\n');
            return msg;
        } catch (Throwable t) {
            String msg = "GraphScript error: " + t.getMessage();
            output.append(msg).append('\n');
            return msg;
        }
    }

    /** Evaluate a single expression and return its value. */
    public Object eval(String expression) {
        return run("return (" + expression + ");");
    }

    /** Define a host-side global available to scripts. */
    public void define(String name, Object value) {
        globals.define(name, value);
    }

    /** Register a host Java callback as a script-callable function. */
    public void defineFunction(String name, Function<Object[], Object> fn) {
        globals.define(name, (Callable) (interp, args) -> fn.apply(args));
    }

    public String getOutput() { return output.toString(); }
    public void clearOutput() { output.setLength(0); log.clear(); }
    public List<Object> getLog() { return log; }
    public Object getLastResult() { return lastResult; }
    public Map<String, Callable> getProcesses() { return processes; }
    public MagicHand getHand() { return hand; }

    /** Invoke a previously-registered process by name. */
    public Object runProcess(String name, Object... args) {
        Callable p = processes.get(name);
        if (p == null) return "No such process: " + name;
        try {
            return p.call(this, args);
        } catch (Throwable t) {
            return "Process '" + name + "' failed: " + t.getMessage();
        }
    }

    // ===========================================================
    // Built-in graph library
    // ===========================================================

    private void installBuiltins() {
        // ---- I/O & utility ----
        globals.define("print", (Callable) (i, a) -> { logArgs(a); return null; });
        globals.define("log",   (Callable) (i, a) -> { logArgs(a); return null; });
        globals.define("len",   (Callable) (i, a) -> lengthOf(a.length > 0 ? a[0] : null));
        globals.define("str",   (Callable) (i, a) -> a.length == 0 ? "" : stringify(a[0]));
        globals.define("num",   (Callable) (i, a) -> a.length == 0 ? 0.0 : toNumber(a[0]));
        globals.define("int",   (Callable) (i, a) -> a.length == 0 ? 0 : (int) toNumber(a[0]));
        globals.define("bool",  (Callable) (i, a) -> a.length == 0 ? false : truthy(a[0]));
        globals.define("type",  (Callable) (i, a) -> a.length == 0 ? "undefined" : typeName(a[0]));
        globals.define("range", (Callable) (i, a) -> rangeFn(a));
        globals.define("sleep", (Callable) (i, a) -> {
            try { Thread.sleep((long) toNumber(a.length > 0 ? a[0] : 0)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return null;
        });
        globals.define("keys",   (Callable) (i, a) -> a[0] instanceof Map ? new ArrayList<>(((Map<?,?>)a[0]).keySet()) : new ArrayList<>());
        globals.define("values", (Callable) (i, a) -> a[0] instanceof Map ? new ArrayList<>(((Map<?,?>)a[0]).values()) : new ArrayList<>());
        globals.define("push",   (Callable) (i, a) -> {
            if (a.length < 2 || !(a[0] instanceof List)) return null;
            @SuppressWarnings("unchecked") List<Object> list = (List<Object>) a[0];
            for (int k = 1; k < a.length; k++) list.add(a[k]);
            return list.size();
        });

        // ---- Raw command bridge ----
        globals.define("cmd", (Callable) (i, a) -> {
            requireHand();
            String c = stringify(a.length > 0 ? a[0] : "");
            return hand.executeCommand(c);
        });
        globals.define("script", (Callable) (i, a) -> {
            requireHand();
            String s = stringify(a.length > 0 ? a[0] : "");
            return Arrays.asList(hand.executeScript(s, null));
        });

        // ---- Listing ----
        globals.define("list", (Callable) (i, a) -> {
            requireHand();
            String t = a.length > 0 ? stringify(a[0]) : "nodes";
            return hand.executeCommand("list " + t);
        });
        globals.define("listNodes",      (Callable) (i, a) -> hand.executeCommand("list nodes"));
        globals.define("listTerminals",  (Callable) (i, a) -> hand.executeCommand("list terminals"));
        globals.define("listSelected",   (Callable) (i, a) -> hand.executeCommand("list selected"));
        globals.define("listConnected",  (Callable) (i, a) -> hand.executeCommand("list connected"));
        globals.define("listDisconnected",(Callable) (i, a) -> hand.executeCommand("list disconnected"));

        // ---- Selection ----
        globals.define("select", (Callable) (i, a) -> {
            requireHand();
            return hand.executeCommand(buildCmd("select", a));
        });
        globals.define("clear", (Callable) (i, a) -> {
            requireHand();
            String t = a.length > 0 ? stringify(a[0]) : "all";
            return hand.executeCommand("clear " + t);
        });

        // ---- Find ----
        globals.define("find", (Callable) (i, a) -> {
            requireHand();
            return hand.executeCommand(buildCmd("find", a));
        });
        globals.define("findNode", (Callable) (i, a) -> {
            if (a.length == 0) return "Usage: findNode(title|pattern)";
            return hand.executeCommand("find node bytitle " + quote(stringify(a[0])));
        });
        globals.define("findNodeByPattern", (Callable) (i, a) -> {
            if (a.length == 0) return "Usage: findNodeByPattern(regex)";
            return hand.executeCommand("find node bypattern " + quote(stringify(a[0])));
        });
        globals.define("findTerminal", (Callable) (i, a) -> {
            if (a.length == 0) return "Usage: findTerminal(label)";
            return hand.executeCommand("find terminal bylabel " + quote(stringify(a[0])));
        });

        // ---- Navigation ----
        globals.define("goto", (Callable) (i, a) -> {
            requireHand();
            if (a.length == 0) return "Usage: goto(target)";
            return gotoTarget(a[0]);
        });
        globals.define("gotoSelected",     (Callable) (i, a) -> hand.executeCommand("goto selected"));
        globals.define("gotoLastNode",     (Callable) (i, a) -> hand.executeCommand("goto lastnode"));
        globals.define("gotoLastTerminal", (Callable) (i, a) -> hand.executeCommand("goto lastterminal"));

        // ---- Connection ----
        globals.define("connect", (Callable) (i, a) -> {
            requireHand();
            if (a.length < 2) return "Usage: connect(from, to)";
            return hand.executeCommand("connect " + idOf(a[0]) + " " + idOf(a[1]));
        });
        globals.define("disconnect", (Callable) (i, a) -> {
            requireHand();
            if (a.length == 0) return "Usage: disconnect(terminal)";
            return hand.executeCommand("disconnect " + idOf(a[0]));
        });

        // ---- Creation ----
        globals.define("create", (Callable) (i, a) -> {
            requireHand();
            if (a.length == 0) return "Usage: create(type, [parent])";
            StringBuilder sb = new StringBuilder("create ").append(stringify(a[0]));
            if (a.length > 1) sb.append(' ').append(idOf(a[1]));
            return hand.executeCommand(sb.toString());
        });
        globals.define("createInput", (Callable) (i, a) -> {
            if (a.length < 2) return "Usage: createInput(type, label)";
            return hand.executeCommand("createinput " + stringify(a[0]) + " " + quote(stringify(a[1])));
        });
        globals.define("createOutput", (Callable) (i, a) -> {
            if (a.length < 2) return "Usage: createOutput(type, label)";
            return hand.executeCommand("createoutput " + stringify(a[0]) + " " + quote(stringify(a[1])));
        });
        globals.define("createModule", (Callable) (i, a) -> {
            if (a.length == 0) return "Usage: createModule(path)";
            return hand.executeCommand("createmodule " + quote(stringify(a[0])));
        });

        // ---- Module configuration ----
        globals.define("setModuleType", (Callable) (i, a) -> {
            if (a.length < 2) return "Usage: setModuleType(node, type)";
            return hand.executeCommand("setmoduletype " + idOf(a[0]) + " " + quote(stringify(a[1])));
        });
        globals.define("setModuleLabel", (Callable) (i, a) -> {
            if (a.length < 2) return "Usage: setModuleLabel(node, label)";
            return hand.executeCommand("setmodulelabel " + idOf(a[0]) + " " + quote(stringify(a[1])));
        });
        globals.define("setOptions", (Callable) (i, a) -> {
            if (a.length < 2) return "Usage: setOptions(terminal, options)";
            return hand.executeCommand("setoptions " + idOf(a[0]) + " " + quote(stringify(a[1])));
        });

        // ---- Value I/O (high-level: positions hand then sets/gets) ----
        globals.define("set", (Callable) (i, a) -> {
            requireHand();
            if (a.length == 0) return "Usage: set(value) or set(target, value)";
            if (a.length == 1) {
                return hand.executeCommand("set " + quote(stringify(a[0])));
            }
            gotoTarget(a[0]);
            return hand.executeCommand("set " + quote(stringify(a[1])));
        });
        globals.define("setValue", (Callable) (i, a) -> {
            if (a.length < 2) return "Usage: setValue(target, value)";
            gotoTarget(a[0]);
            return hand.executeCommand("set " + quote(stringify(a[1])));
        });
        globals.define("get", (Callable) (i, a) -> {
            requireHand();
            if (a.length == 0) return hand.executeCommand("get");
            gotoTarget(a[0]);
            return hand.executeCommand("get");
        });
        globals.define("getValue", (Callable) (i, a) -> {
            if (a.length == 0) return "Usage: getValue(target)";
            gotoTarget(a[0]);
            return hand.executeCommand("get");
        });
        globals.define("patch", (Callable) (i, a) -> {
            requireHand();
            if (a.length < 2) return "Usage: patch(search, replace) or patch(target, search, replace)";
            // Call MagicHand directly: quoting the payload into a command string and
            // re-parsing it mangles embedded quotes, backslashes and newlines.
            if (a.length == 2) {
                return hand.patchValue(stringify(a[0]), stringify(a[1]), Integer.MAX_VALUE);
            }
            gotoTarget(a[0]);
            return hand.patchValue(stringify(a[1]), stringify(a[2]), Integer.MAX_VALUE);
        });
        globals.define("patchFirst", (Callable) (i, a) -> {
            requireHand();
            if (a.length < 2) return "Usage: patchFirst(search, replace) or patchFirst(target, search, replace)";
            if (a.length == 2) {
                return hand.patchValue(stringify(a[0]), stringify(a[1]), 1);
            }
            gotoTarget(a[0]);
            return hand.patchValue(stringify(a[1]), stringify(a[2]), 1);
        });
        globals.define("append", (Callable) (i, a) -> {
            requireHand();
            if (a.length == 1) {
                return hand.executeCommand("append " + quote(stringify(a[0])));
            }
            if (a.length >= 2) {
                gotoTarget(a[0]);
                return hand.executeCommand("append " + quote(stringify(a[1])));
            }
            return "Usage: append(value) or append(target, value)";
        });

        // ---- Identification ----
        globals.define("getid", (Callable) (i, a) -> {
            if (a.length < 2) return "Usage: getid(node, terminalLabel)";
            return hand.executeCommand("getid " + idOf(a[0]) + " " + quote(stringify(a[1])));
        });
        globals.define("nodeId", (Callable) (i, a) -> {
            if (a.length == 0) return -1;
            return idOfStrict(a[0]);
        });
        globals.define("info", (Callable) (i, a) -> {
            if (a.length == 0) return hand.executeCommand("info");
            return hand.executeCommand("info " + idOf(a[0]));
        });
        globals.define("refresh", (Callable) (i, a) -> hand.executeCommand("refresh"));
        globals.define("del",     (Callable) (i, a) -> hand.executeCommand("delete selected"));
        globals.define("deleteSelected", (Callable) (i, a) -> hand.executeCommand("delete selected"));

        // ---- Process registration ----
        globals.define("process", (Callable) (i, a) -> {
            if (a.length < 2 || !(a[1] instanceof Callable)) {
                return "Usage: process(name, function)";
            }
            String name = stringify(a[0]);
            processes.put(name, (Callable) a[1]);
            return name;
        });
        globals.define("runProcess", (Callable) (i, a) -> {
            if (a.length == 0) return "Usage: runProcess(name, ...args)";
            String name = stringify(a[0]);
            Object[] rest = new Object[a.length - 1];
            System.arraycopy(a, 1, rest, 0, rest.length);
            return runProcess(name, rest);
        });
        globals.define("processes", (Callable) (i, a) -> new ArrayList<>(processes.keySet()));

        // ---- Convenience: assemble high-level chains ----
        globals.define("chain", (Callable) (i, a) -> {
            if (a.length == 0 || !(a[0] instanceof List)) {
                return "Usage: chain([nodeA, nodeB, ...], 'outLabel', 'inLabel')";
            }
            @SuppressWarnings("unchecked")
            List<Object> nodes = (List<Object>) a[0];
            String outLabel = a.length > 1 ? stringify(a[1]) : "out";
            String inLabel  = a.length > 2 ? stringify(a[2]) : "in";
            int connected = 0;
            for (int k = 0; k < nodes.size() - 1; k++) {
                Object outId = hand.executeCommand("getid " + idOf(nodes.get(k))     + " " + quote(outLabel));
                Object inId  = hand.executeCommand("getid " + idOf(nodes.get(k + 1)) + " " + quote(inLabel));
                if (outId instanceof Integer && inId instanceof Integer) {
                    Object r = hand.executeCommand("connect " + outId + " " + inId);
                    if (!(r instanceof String && ((String) r).startsWith("Error"))) connected++;
                }
            }
            return connected;
        });
    }

    // ===========================================================
    // Internal helpers
    // ===========================================================

    private void requireHand() {
        if (hand == null) throw new ScriptError("No MagicHand bound to this GraphScript", -1);
    }

    private void logArgs(Object[] a) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(stringify(a[i]));
        }
        String line = sb.toString();
        output.append(line).append('\n');
        log.add(line);
        System.out.println("[GraphScript] " + line);
    }

    /** Convert any script value into the textual id understood by MagicHand. */
    private String idOf(Object v) {
        if (v == null) return "-1";
        if (v instanceof Number)        return String.valueOf(((Number) v).intValue());
        if (v instanceof Node)          return String.valueOf(hand.getNodeId((Node) v));
        if (v instanceof com.jinteractive.gui.nodes.Node.Port)
            return String.valueOf(hand.getTerminalId((com.jinteractive.gui.nodes.Node.Port) v));
        return stringify(v);
    }

    private int idOfStrict(Object v) {
        if (v instanceof Number)       return ((Number) v).intValue();
        if (v instanceof Node)         return hand.getNodeId((Node) v);
        if (v instanceof com.jinteractive.gui.nodes.Node.Port)
            return hand.getTerminalId((com.jinteractive.gui.nodes.Node.Port) v);
        try { return Integer.parseInt(stringify(v)); } catch (NumberFormatException e) { return -1; }
    }

    private Object gotoTarget(Object v) {
        if (v instanceof Number || v instanceof Node || v instanceof com.jinteractive.gui.nodes.Node.Port) {
            return hand.executeCommand("goto " + idOf(v));
        }
        String s = stringify(v);
        try {
            Integer.parseInt(s);
            return hand.executeCommand("goto " + s);
        } catch (NumberFormatException e) {
            return hand.executeCommand("goto " + s);
        }
    }

    private String buildCmd(String head, Object[] args) {
        StringBuilder sb = new StringBuilder(head);
        for (Object a : args) {
            sb.append(' ');
            String s = stringify(a);
            if (s.indexOf(' ') >= 0) sb.append(quote(s));
            else                     sb.append(s);
        }
        return sb.toString();
    }

    private static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static int lengthOf(Object o) {
        if (o == null) return 0;
        if (o instanceof String)     return ((String) o).length();
        if (o instanceof Collection) return ((Collection<?>) o).size();
        if (o instanceof Map)        return ((Map<?,?>) o).size();
        if (o instanceof Object[])   return ((Object[]) o).length;
        return 0;
    }

    private static List<Object> rangeFn(Object[] a) {
        int start = 0, end, step = 1;
        if (a.length == 1) end = (int) toNumber(a[0]);
        else if (a.length >= 2) {
            start = (int) toNumber(a[0]);
            end   = (int) toNumber(a[1]);
            if (a.length >= 3) step = (int) toNumber(a[2]);
        } else end = 0;
        List<Object> out = new ArrayList<>();
        if (step == 0) return out;
        if (step > 0) for (int v = start; v < end; v += step) out.add(v);
        else          for (int v = start; v > end; v += step) out.add(v);
        return out;
    }

    // ===========================================================
    // Lexer
    // ===========================================================

    private enum TT {
        NUMBER, STRING, IDENT, KEYWORD,
        LPAREN, RPAREN, LBRACE, RBRACE, LBRACKET, RBRACKET,
        COMMA, SEMI, COLON, DOT, QUESTION,
        PLUS, MINUS, STAR, SLASH, PERCENT,
        EQ, EQEQ, EQEQEQ, NEQ, NEQEQ, LT, GT, LTE, GTE,
        AND, OR, NOT, ASSIGN,
        PLUSEQ, MINUSEQ, STAREQ, SLASHEQ,
        PLUSPLUS, MINUSMINUS,
        ARROW, EOF
    }

    private static final Set<String> KEYWORDS = Set.of(
            "var","let","const","if","else","while","for","of","in","function",
            "return","break","continue","true","false","null","undefined",
            "try","catch","finally","throw","new","typeof"
    );

    private static final class Token {
        final TT type; final String text; final Object value; final int line;
        Token(TT t, String s, Object v, int l) { type=t; text=s; value=v; line=l; }
    }

    private static final class Lexer {
        private final String src;
        private int pos = 0, line = 1;
        Lexer(String src) { this.src = src; }

        List<Token> tokenize() {
            List<Token> out = new ArrayList<>();
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if (c == '\n') { line++; pos++; continue; }
                if (Character.isWhitespace(c)) { pos++; continue; }
                if (c == '/' && peek(1) == '/') { while (pos < src.length() && src.charAt(pos) != '\n') pos++; continue; }
                if (c == '/' && peek(1) == '*') {
                    pos += 2;
                    while (pos < src.length() - 1 && !(src.charAt(pos) == '*' && src.charAt(pos + 1) == '/')) {
                        if (src.charAt(pos) == '\n') line++;
                        pos++;
                    }
                    pos += 2; continue;
                }
                if (c == '#') { while (pos < src.length() && src.charAt(pos) != '\n') pos++; continue; }
                if (Character.isDigit(c) || (c == '.' && pos + 1 < src.length() && Character.isDigit(src.charAt(pos + 1)))) {
                    int start = pos; boolean dot = false;
                    while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) {
                        if (src.charAt(pos) == '.') { if (dot) break; dot = true; }
                        pos++;
                    }
                    String num = src.substring(start, pos);
                    out.add(new Token(TT.NUMBER, num, Double.parseDouble(num), line));
                    continue;
                }
                if (c == '"' || c == '\'') {
                    char q = c; pos++; StringBuilder sb = new StringBuilder();
                    while (pos < src.length() && src.charAt(pos) != q) {
                        char ch = src.charAt(pos);
                        if (ch == '\\' && pos + 1 < src.length()) {
                            char n = src.charAt(pos + 1);
                            switch (n) {
                                case 'n': sb.append('\n'); break;
                                case 't': sb.append('\t'); break;
                                case 'r': sb.append('\r'); break;
                                case 'b': sb.append('\b'); break;
                                case 'f': sb.append('\f'); break;
                                case '\\': sb.append('\\'); break;
                                case '"': sb.append('"'); break;
                                case '\'': sb.append('\''); break;
                                case '0': sb.append('\0'); break;
                                default: sb.append(n);
                            }
                            pos += 2;
                        } else {
                            if (ch == '\n') line++;
                            sb.append(ch); pos++;
                        }
                    }
                    if (pos >= src.length()) throw new ScriptError("Unterminated string", line);
                    pos++;
                    out.add(new Token(TT.STRING, sb.toString(), sb.toString(), line));
                    continue;
                }
                if (c == '`') {
                    pos++; StringBuilder sb = new StringBuilder();
                    while (pos < src.length() && src.charAt(pos) != '`') {
                        char ch = src.charAt(pos);
                        if (ch == '\n') line++;
                        if (ch == '\\' && pos + 1 < src.length()) { sb.append(src.charAt(pos + 1)); pos += 2; continue; }
                        sb.append(ch); pos++;
                    }
                    if (pos >= src.length()) throw new ScriptError("Unterminated template literal", line);
                    pos++;
                    out.add(new Token(TT.STRING, sb.toString(), sb.toString(), line));
                    continue;
                }
                if (Character.isLetter(c) || c == '_' || c == '$') {
                    int start = pos;
                    while (pos < src.length() && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_' || src.charAt(pos) == '$')) pos++;
                    String id = src.substring(start, pos);
                    out.add(new Token(KEYWORDS.contains(id) ? TT.KEYWORD : TT.IDENT, id, id, line));
                    continue;
                }
                Token op = readOperator();
                if (op != null) { out.add(op); continue; }
                throw new ScriptError("Unexpected character '" + c + "'", line);
            }
            out.add(new Token(TT.EOF, "", null, line));
            return out;
        }

        private char peek(int n) { return pos + n < src.length() ? src.charAt(pos + n) : '\0'; }

        private Token readOperator() {
            char c = src.charAt(pos);
            char n = peek(1), nn = peek(2);
            int l = line;
            switch (c) {
                case '+':
                    if (n == '+') { pos += 2; return new Token(TT.PLUSPLUS, "++", null, l); }
                    if (n == '=') { pos += 2; return new Token(TT.PLUSEQ, "+=", null, l); }
                    pos++; return new Token(TT.PLUS, "+", null, l);
                case '-':
                    if (n == '-') { pos += 2; return new Token(TT.MINUSMINUS, "--", null, l); }
                    if (n == '=') { pos += 2; return new Token(TT.MINUSEQ, "-=", null, l); }
                    pos++; return new Token(TT.MINUS, "-", null, l);
                case '*':
                    if (n == '=') { pos += 2; return new Token(TT.STAREQ, "*=", null, l); }
                    pos++; return new Token(TT.STAR, "*", null, l);
                case '/':
                    if (n == '=') { pos += 2; return new Token(TT.SLASHEQ, "/=", null, l); }
                    pos++; return new Token(TT.SLASH, "/", null, l);
                case '%': pos++; return new Token(TT.PERCENT, "%", null, l);
                case '=':
                    if (n == '=' && nn == '=') { pos += 3; return new Token(TT.EQEQEQ, "===", null, l); }
                    if (n == '=') { pos += 2; return new Token(TT.EQEQ, "==", null, l); }
                    if (n == '>') { pos += 2; return new Token(TT.ARROW, "=>", null, l); }
                    pos++; return new Token(TT.ASSIGN, "=", null, l);
                case '!':
                    if (n == '=' && nn == '=') { pos += 3; return new Token(TT.NEQEQ, "!==", null, l); }
                    if (n == '=') { pos += 2; return new Token(TT.NEQ, "!=", null, l); }
                    pos++; return new Token(TT.NOT, "!", null, l);
                case '<':
                    if (n == '=') { pos += 2; return new Token(TT.LTE, "<=", null, l); }
                    pos++; return new Token(TT.LT, "<", null, l);
                case '>':
                    if (n == '=') { pos += 2; return new Token(TT.GTE, ">=", null, l); }
                    pos++; return new Token(TT.GT, ">", null, l);
                case '&':
                    if (n == '&') { pos += 2; return new Token(TT.AND, "&&", null, l); }
                    return null;
                case '|':
                    if (n == '|') { pos += 2; return new Token(TT.OR, "||", null, l); }
                    return null;
                case '(': pos++; return new Token(TT.LPAREN, "(", null, l);
                case ')': pos++; return new Token(TT.RPAREN, ")", null, l);
                case '{': pos++; return new Token(TT.LBRACE, "{", null, l);
                case '}': pos++; return new Token(TT.RBRACE, "}", null, l);
                case '[': pos++; return new Token(TT.LBRACKET, "[", null, l);
                case ']': pos++; return new Token(TT.RBRACKET, "]", null, l);
                case ',': pos++; return new Token(TT.COMMA, ",", null, l);
                case ';': pos++; return new Token(TT.SEMI, ";", null, l);
                case ':': pos++; return new Token(TT.COLON, ":", null, l);
                case '.': pos++; return new Token(TT.DOT, ".", null, l);
                case '?': pos++; return new Token(TT.QUESTION, "?", null, l);
            }
            return null;
        }
    }

    // ===========================================================
    // AST nodes
    // ===========================================================

    private interface Stmt { int line(); }
    private interface Expr extends Stmt {}

    private static class Lit implements Expr { final Object v; final int l; Lit(Object v,int l){this.v=v;this.l=l;} public int line(){return l;} }
    private static class Var implements Expr { final String n; final int l; Var(String n,int l){this.n=n;this.l=l;} public int line(){return l;} }
    private static class Bin implements Expr { final String op; final Expr a,b; final int l; Bin(String op,Expr a,Expr b,int l){this.op=op;this.a=a;this.b=b;this.l=l;} public int line(){return l;} }
    private static class Un  implements Expr { final String op; final Expr e; final boolean prefix; final int l; Un(String op,Expr e,boolean p,int l){this.op=op;this.e=e;this.prefix=p;this.l=l;} public int line(){return l;} }
    private static class Logical implements Expr { final String op; final Expr a,b; final int l; Logical(String op,Expr a,Expr b,int l){this.op=op;this.a=a;this.b=b;this.l=l;} public int line(){return l;} }
    private static class Cond implements Expr { final Expr c,a,b; final int l; Cond(Expr c,Expr a,Expr b,int l){this.c=c;this.a=a;this.b=b;this.l=l;} public int line(){return l;} }
    private static class Assign implements Expr { final Expr target; final String op; final Expr value; final int l; Assign(Expr t,String op,Expr v,int l){this.target=t;this.op=op;this.value=v;this.l=l;} public int line(){return l;} }
    private static class Call implements Expr { final Expr callee; final List<Expr> args; final int l; Call(Expr c,List<Expr> a,int l){this.callee=c;this.args=a;this.l=l;} public int line(){return l;} }
    private static class Member implements Expr { final Expr obj; final String name; final int l; Member(Expr o,String n,int l){this.obj=o;this.name=n;this.l=l;} public int line(){return l;} }
    private static class Index implements Expr { final Expr obj, idx; final int l; Index(Expr o,Expr i,int l){this.obj=o;this.idx=i;this.l=l;} public int line(){return l;} }
    private static class Arr implements Expr { final List<Expr> items; final int l; Arr(List<Expr> i,int l){this.items=i;this.l=l;} public int line(){return l;} }
    private static class Obj implements Expr { final List<String> keys; final List<Expr> vals; final int l; Obj(List<String> k,List<Expr> v,int l){this.keys=k;this.vals=v;this.l=l;} public int line(){return l;} }
    private static class Fun implements Expr { final String name; final List<String> params; final List<Stmt> body; final boolean arrow; final Expr arrowExpr; final int l;
        Fun(String n,List<String> p,List<Stmt> b,boolean a,Expr ae,int l){this.name=n;this.params=p;this.body=b;this.arrow=a;this.arrowExpr=ae;this.l=l;} public int line(){return l;} }

    private static class VarDecl implements Stmt { final String kind; final String name; final Expr init; final int l; VarDecl(String k,String n,Expr i,int l){this.kind=k;this.name=n;this.init=i;this.l=l;} public int line(){return l;} }
    private static class Block implements Stmt { final List<Stmt> body; final int l; Block(List<Stmt> b,int l){this.body=b;this.l=l;} public int line(){return l;} }
    private static class If implements Stmt { final Expr c; final Stmt t,e; final int l; If(Expr c,Stmt t,Stmt e,int l){this.c=c;this.t=t;this.e=e;this.l=l;} public int line(){return l;} }
    private static class While implements Stmt { final Expr c; final Stmt body; final int l; While(Expr c,Stmt b,int l){this.c=c;this.body=b;this.l=l;} public int line(){return l;} }
    private static class For implements Stmt { final Stmt init; final Expr cond, step; final Stmt body; final int l; For(Stmt i,Expr c,Expr s,Stmt b,int l){this.init=i;this.cond=c;this.step=s;this.body=b;this.l=l;} public int line(){return l;} }
    private static class ForOf implements Stmt { final String kind; final String name; final Expr iter; final Stmt body; final int l; ForOf(String k,String n,Expr i,Stmt b,int l){this.kind=k;this.name=n;this.iter=i;this.body=b;this.l=l;} public int line(){return l;} }
    private static class Return implements Stmt { final Expr e; final int l; Return(Expr e,int l){this.e=e;this.l=l;} public int line(){return l;} }
    private static class Break  implements Stmt { final int l; Break(int l){this.l=l;} public int line(){return l;} }
    private static class Continue implements Stmt { final int l; Continue(int l){this.l=l;} public int line(){return l;} }
    private static class FunDecl implements Stmt { final Fun fun; FunDecl(Fun f){this.fun=f;} public int line(){return fun.l;} }
    private static class Throw implements Stmt { final Expr e; final int l; Throw(Expr e,int l){this.e=e;this.l=l;} public int line(){return l;} }
    private static class Try implements Stmt { final Block tryB; final String errName; final Block catchB; final Block finallyB; final int l;
        Try(Block t,String n,Block c,Block f,int l){this.tryB=t;this.errName=n;this.catchB=c;this.finallyB=f;this.l=l;} public int line(){return l;} }

    // ===========================================================
    // Parser
    // ===========================================================

    private static final class Parser {
        private final List<Token> toks;
        private int pos = 0;
        Parser(List<Token> t) { this.toks = t; }

        List<Stmt> parseProgram() {
            List<Stmt> out = new ArrayList<>();
            while (!eof()) out.add(parseStmt());
            return out;
        }

        private Stmt parseStmt() {
            Token t = peek();
            if (t.type == TT.KEYWORD) {
                switch (t.text) {
                    case "var": case "let": case "const": return parseVarDecl();
                    case "if": return parseIf();
                    case "while": return parseWhile();
                    case "for": return parseFor();
                    case "function": return parseFunDecl();
                    case "return": return parseReturn();
                    case "break":  advance(); consume(TT.SEMI); return new Break(t.line);
                    case "continue": advance(); consume(TT.SEMI); return new Continue(t.line);
                    case "throw": advance(); Expr te = parseExpression(); consume(TT.SEMI); return new Throw(te, t.line);
                    case "try": return parseTry();
                }
            }
            if (t.type == TT.LBRACE) return parseBlock();
            if (t.type == TT.SEMI) { advance(); return new Block(new ArrayList<>(), t.line); }
            Expr e = parseExpression();
            consume(TT.SEMI);
            return e;
        }

        private Stmt parseVarDecl() {
            Token kind = advance();
            Token name = expect(TT.IDENT, "variable name");
            Expr init = null;
            if (match(TT.ASSIGN)) init = parseExpression();
            consume(TT.SEMI);
            return new VarDecl(kind.text, name.text, init, kind.line);
        }

        private Stmt parseIf() {
            Token tok = advance();
            expect(TT.LPAREN, "(");
            Expr c = parseExpression();
            expect(TT.RPAREN, ")");
            Stmt t = parseStmt();
            Stmt e = null;
            if (peek().type == TT.KEYWORD && peek().text.equals("else")) { advance(); e = parseStmt(); }
            return new If(c, t, e, tok.line);
        }

        private Stmt parseWhile() {
            Token tok = advance();
            expect(TT.LPAREN, "(");
            Expr c = parseExpression();
            expect(TT.RPAREN, ")");
            return new While(c, parseStmt(), tok.line);
        }

        private Stmt parseFor() {
            Token tok = advance();
            expect(TT.LPAREN, "(");
            // Detect for...of
            int save = pos;
            String forKind = null, varName = null;
            if (peek().type == TT.KEYWORD && (peek().text.equals("var") || peek().text.equals("let") || peek().text.equals("const"))) {
                forKind = advance().text;
                if (peek().type == TT.IDENT) {
                    varName = advance().text;
                    if (peek().type == TT.KEYWORD && peek().text.equals("of")) {
                        advance();
                        Expr iter = parseExpression();
                        expect(TT.RPAREN, ")");
                        return new ForOf(forKind, varName, iter, parseStmt(), tok.line);
                    }
                }
                pos = save;
            } else if (peek().type == TT.IDENT) {
                String n = advance().text;
                if (peek().type == TT.KEYWORD && peek().text.equals("of")) {
                    advance();
                    Expr iter = parseExpression();
                    expect(TT.RPAREN, ")");
                    return new ForOf("let", n, iter, parseStmt(), tok.line);
                }
                pos = save;
            }
            // Classic for
            Stmt init = null;
            if (!match(TT.SEMI)) {
                if (peek().type == TT.KEYWORD && (peek().text.equals("var") || peek().text.equals("let") || peek().text.equals("const"))) {
                    init = parseVarDecl();
                } else {
                    init = parseExpression();
                    consume(TT.SEMI);
                }
            }
            Expr cond = null;
            if (!match(TT.SEMI)) { cond = parseExpression(); expect(TT.SEMI, ";"); }
            Expr step = null;
            if (peek().type != TT.RPAREN) step = parseExpression();
            expect(TT.RPAREN, ")");
            return new For(init, cond, step, parseStmt(), tok.line);
        }

        private Stmt parseFunDecl() {
            Token tok = advance();
            Token name = expect(TT.IDENT, "function name");
            List<String> params = parseParams();
            Block body = parseBlock();
            Fun fun = new Fun(name.text, params, body.body, false, null, tok.line);
            return new FunDecl(fun);
        }

        private List<String> parseParams() {
            expect(TT.LPAREN, "(");
            List<String> params = new ArrayList<>();
            if (peek().type != TT.RPAREN) {
                params.add(expect(TT.IDENT, "parameter").text);
                while (match(TT.COMMA)) params.add(expect(TT.IDENT, "parameter").text);
            }
            expect(TT.RPAREN, ")");
            return params;
        }

        private Stmt parseReturn() {
            Token tok = advance();
            Expr e = null;
            if (peek().type != TT.SEMI && peek().type != TT.RBRACE && peek().type != TT.EOF) {
                e = parseExpression();
            }
            consume(TT.SEMI);
            return new Return(e, tok.line);
        }

        private Stmt parseTry() {
            Token tok = advance();
            Block tryB = parseBlock();
            String errName = null; Block catchB = null; Block finallyB = null;
            if (peek().type == TT.KEYWORD && peek().text.equals("catch")) {
                advance();
                if (match(TT.LPAREN)) {
                    errName = expect(TT.IDENT, "catch variable").text;
                    expect(TT.RPAREN, ")");
                }
                catchB = parseBlock();
            }
            if (peek().type == TT.KEYWORD && peek().text.equals("finally")) {
                advance();
                finallyB = parseBlock();
            }
            return new Try(tryB, errName, catchB, finallyB, tok.line);
        }

        private Block parseBlock() {
            Token tok = expect(TT.LBRACE, "{");
            List<Stmt> body = new ArrayList<>();
            while (peek().type != TT.RBRACE && !eof()) body.add(parseStmt());
            expect(TT.RBRACE, "}");
            return new Block(body, tok.line);
        }

        // ---- expressions ----
        private Expr parseExpression() { return parseAssign(); }

        private Expr parseAssign() {
            Expr left = parseTernary();
            Token t = peek();
            switch (t.type) {
                case ASSIGN: case PLUSEQ: case MINUSEQ: case STAREQ: case SLASHEQ:
                    advance();
                    Expr value = parseAssign();
                    if (!(left instanceof Var || left instanceof Member || left instanceof Index)) {
                        throw new ScriptError("Invalid assignment target", t.line);
                    }
                    return new Assign(left, t.text, value, t.line);
                default:
                    // Detect arrow function: (a, b) => expr   or   x => expr
                    return left;
            }
        }

        private Expr parseTernary() {
            Expr c = parseLogicalOr();
            if (peek().type == TT.QUESTION) {
                int l = advance().line;
                Expr a = parseAssign();
                expect(TT.COLON, ":");
                Expr b = parseAssign();
                return new Cond(c, a, b, l);
            }
            return c;
        }

        private Expr parseLogicalOr() {
            Expr a = parseLogicalAnd();
            while (peek().type == TT.OR) { int l = advance().line; Expr b = parseLogicalAnd(); a = new Logical("||", a, b, l); }
            return a;
        }

        private Expr parseLogicalAnd() {
            Expr a = parseEquality();
            while (peek().type == TT.AND) { int l = advance().line; Expr b = parseEquality(); a = new Logical("&&", a, b, l); }
            return a;
        }

        private Expr parseEquality() {
            Expr a = parseComparison();
            while (peek().type == TT.EQEQ || peek().type == TT.NEQ || peek().type == TT.EQEQEQ || peek().type == TT.NEQEQ) {
                Token t = advance(); Expr b = parseComparison(); a = new Bin(t.text, a, b, t.line);
            }
            return a;
        }

        private Expr parseComparison() {
            Expr a = parseAdditive();
            while (peek().type == TT.LT || peek().type == TT.GT || peek().type == TT.LTE || peek().type == TT.GTE) {
                Token t = advance(); Expr b = parseAdditive(); a = new Bin(t.text, a, b, t.line);
            }
            return a;
        }

        private Expr parseAdditive() {
            Expr a = parseMultiplicative();
            while (peek().type == TT.PLUS || peek().type == TT.MINUS) {
                Token t = advance(); Expr b = parseMultiplicative(); a = new Bin(t.text, a, b, t.line);
            }
            return a;
        }

        private Expr parseMultiplicative() {
            Expr a = parseUnary();
            while (peek().type == TT.STAR || peek().type == TT.SLASH || peek().type == TT.PERCENT) {
                Token t = advance(); Expr b = parseUnary(); a = new Bin(t.text, a, b, t.line);
            }
            return a;
        }

        private Expr parseUnary() {
            Token t = peek();
            if (t.type == TT.NOT || t.type == TT.MINUS || t.type == TT.PLUS
                    || t.type == TT.PLUSPLUS || t.type == TT.MINUSMINUS) {
                advance();
                Expr e = parseUnary();
                return new Un(t.text, e, true, t.line);
            }
            if (t.type == TT.KEYWORD && t.text.equals("typeof")) {
                advance();
                Expr e = parseUnary();
                return new Un("typeof", e, true, t.line);
            }
            return parsePostfix();
        }

        private Expr parsePostfix() {
            Expr e = parseCallChain();
            while (peek().type == TT.PLUSPLUS || peek().type == TT.MINUSMINUS) {
                Token t = advance();
                e = new Un(t.text, e, false, t.line);
            }
            return e;
        }

        private Expr parseCallChain() {
            Expr e = parsePrimary();
            while (true) {
                Token t = peek();
                if (t.type == TT.LPAREN) {
                    advance();
                    List<Expr> args = new ArrayList<>();
                    if (peek().type != TT.RPAREN) {
                        args.add(parseExpression());
                        while (match(TT.COMMA)) args.add(parseExpression());
                    }
                    expect(TT.RPAREN, ")");
                    e = new Call(e, args, t.line);
                } else if (t.type == TT.DOT) {
                    advance();
                    Token name = peek();
                    if (name.type != TT.IDENT && name.type != TT.KEYWORD) throw new ScriptError("Expected property name", name.line);
                    advance();
                    e = new Member(e, name.text, t.line);
                } else if (t.type == TT.LBRACKET) {
                    advance();
                    Expr idx = parseExpression();
                    expect(TT.RBRACKET, "]");
                    e = new Index(e, idx, t.line);
                } else break;
            }
            return e;
        }

        private Expr parsePrimary() {
            Token t = peek();
            switch (t.type) {
                case NUMBER: advance(); return new Lit(((Double) t.value), t.line);
                case STRING: advance(); return new Lit(t.value, t.line);
                case KEYWORD:
                    switch (t.text) {
                        case "true":      advance(); return new Lit(Boolean.TRUE, t.line);
                        case "false":     advance(); return new Lit(Boolean.FALSE, t.line);
                        case "null":      advance(); return new Lit(null, t.line);
                        case "undefined": advance(); return new Lit(null, t.line);
                        case "function":  return parseFunctionExpr();
                    }
                    throw new ScriptError("Unexpected keyword '" + t.text + "'", t.line);
                case IDENT: {
                    // Possible arrow: x => ...
                    int save = pos;
                    advance();
                    if (peek().type == TT.ARROW) {
                        advance();
                        return parseArrowBody(List.of(t.text), t.line);
                    }
                    pos = save;
                    advance();
                    return new Var(t.text, t.line);
                }
                case LPAREN: {
                    if (tryParseArrowParams()) {
                        return parseArrowFromParen(t.line);
                    }
                    advance();
                    Expr e = parseExpression();
                    expect(TT.RPAREN, ")");
                    return e;
                }
                case LBRACKET: {
                    advance();
                    List<Expr> items = new ArrayList<>();
                    if (peek().type != TT.RBRACKET) {
                        items.add(parseExpression());
                        while (match(TT.COMMA)) {
                            if (peek().type == TT.RBRACKET) break;
                            items.add(parseExpression());
                        }
                    }
                    expect(TT.RBRACKET, "]");
                    return new Arr(items, t.line);
                }
                case LBRACE: {
                    advance();
                    List<String> keys = new ArrayList<>();
                    List<Expr> vals = new ArrayList<>();
                    if (peek().type != TT.RBRACE) {
                        do {
                            Token k = peek();
                            String key;
                            if (k.type == TT.IDENT || k.type == TT.KEYWORD) { advance(); key = k.text; }
                            else if (k.type == TT.STRING) { advance(); key = (String) k.value; }
                            else if (k.type == TT.NUMBER) { advance(); key = k.text; }
                            else throw new ScriptError("Expected property name", k.line);
                            expect(TT.COLON, ":");
                            keys.add(key);
                            vals.add(parseExpression());
                        } while (match(TT.COMMA) && peek().type != TT.RBRACE);
                    }
                    expect(TT.RBRACE, "}");
                    return new Obj(keys, vals, t.line);
                }
                default:
                    throw new ScriptError("Unexpected token '" + t.text + "'", t.line);
            }
        }

        private boolean tryParseArrowParams() {
            int save = pos;
            try {
                expect(TT.LPAREN, "(");
                if (peek().type != TT.RPAREN) {
                    if (peek().type != TT.IDENT) { pos = save; return false; }
                    advance();
                    while (match(TT.COMMA)) {
                        if (peek().type != TT.IDENT) { pos = save; return false; }
                        advance();
                    }
                }
                if (peek().type != TT.RPAREN) { pos = save; return false; }
                advance();
                boolean isArrow = peek().type == TT.ARROW;
                pos = save;
                return isArrow;
            } catch (Exception e) {
                pos = save; return false;
            }
        }

        private Expr parseArrowFromParen(int line) {
            List<String> params = parseParams();
            expect(TT.ARROW, "=>");
            return parseArrowBody(params, line);
        }

        private Expr parseArrowBody(List<String> params, int line) {
            if (peek().type == TT.LBRACE) {
                Block b = parseBlock();
                return new Fun(null, params, b.body, true, null, line);
            }
            Expr e = parseAssign();
            return new Fun(null, params, null, true, e, line);
        }

        private Expr parseFunctionExpr() {
            Token tok = advance();
            String name = null;
            if (peek().type == TT.IDENT) name = advance().text;
            List<String> params = parseParams();
            Block body = parseBlock();
            return new Fun(name, params, body.body, false, null, tok.line);
        }

        private boolean eof() { return peek().type == TT.EOF; }
        private Token peek() { return toks.get(pos); }
        private Token advance() { return toks.get(pos++); }
        private boolean match(TT type) { if (peek().type == type) { advance(); return true; } return false; }
        private void consume(TT type) { if (peek().type == type) advance(); }
        private Token expect(TT type, String what) {
            Token t = peek();
            if (t.type != type) throw new ScriptError("Expected " + what + " but got '" + t.text + "'", t.line);
            return advance();
        }
    }

    // ===========================================================
    // Environment
    // ===========================================================

    private static final class Environment {
        private final Environment parent;
        private final Map<String, Object> vars = new HashMap<>();
        Environment(Environment parent) { this.parent = parent; }

        void define(String name, Object value) { vars.put(name, value); }

        Object get(String name, int line) {
            if (vars.containsKey(name)) return vars.get(name);
            if (parent != null) return parent.get(name, line);
            throw new ScriptError("Undefined variable: " + name, line);
        }

        void set(String name, Object value, int line) {
            if (vars.containsKey(name)) { vars.put(name, value); return; }
            if (parent != null) { parent.set(name, value, line); return; }
            throw new ScriptError("Undefined variable: " + name, line);
        }

        boolean has(String name) {
            if (vars.containsKey(name)) return true;
            return parent != null && parent.has(name);
        }
    }

    // ===========================================================
    // Callable
    // ===========================================================

    @FunctionalInterface
    public interface Callable {
        Object call(GraphScript gs, Object[] args);
    }

    private final class UserFunction implements Callable {
        private final Fun decl;
        private final Environment closure;
        UserFunction(Fun decl, Environment closure) { this.decl = decl; this.closure = closure; }
        @Override
        public Object call(GraphScript gs, Object[] args) {
            Environment env = new Environment(closure);
            for (int i = 0; i < decl.params.size(); i++) {
                env.define(decl.params.get(i), i < args.length ? args[i] : null);
            }
            try {
                if (decl.arrow && decl.arrowExpr != null) {
                    return eval(decl.arrowExpr, env);
                }
                if (decl.body != null) {
                    for (Stmt s : decl.body) exec(s, env);
                }
            } catch (ReturnSignal r) {
                return r.value;
            }
            return null;
        }
    }

    // ===========================================================
    // Interpreter
    // ===========================================================

    private static final class ReturnSignal   extends RuntimeException { final Object value; ReturnSignal(Object v){super(null,null,false,false); this.value=v;} }
    private static final class BreakSignal    extends RuntimeException { BreakSignal(){super(null,null,false,false);} }
    private static final class ContinueSignal extends RuntimeException { ContinueSignal(){super(null,null,false,false);} }
    private static final class ThrowSignal    extends RuntimeException { final Object value; ThrowSignal(Object v){super(null,null,false,false); this.value=v;} }

    public static final class ScriptError extends RuntimeException {
        public final int line;
        public ScriptError(String msg, int line) { super(msg); this.line = line; }
    }

    private Object exec(Stmt s, Environment env) {
        if (s instanceof Expr)     return eval((Expr) s, env);
        if (s instanceof VarDecl)  { VarDecl v = (VarDecl) s; env.define(v.name, v.init == null ? null : eval(v.init, env)); return null; }
        if (s instanceof Block) {
            Environment scoped = new Environment(env);
            Object last = null;
            for (Stmt b : ((Block) s).body) last = exec(b, scoped);
            return last;
        }
        if (s instanceof If) {
            If i = (If) s;
            if (truthy(eval(i.c, env))) return exec(i.t, env);
            if (i.e != null)            return exec(i.e, env);
            return null;
        }
        if (s instanceof While) {
            While w = (While) s;
            while (truthy(eval(w.c, env))) {
                try { exec(w.body, env); } catch (BreakSignal b) { break; } catch (ContinueSignal c) { /* */ }
            }
            return null;
        }
        if (s instanceof For) {
            For f = (For) s;
            Environment scoped = new Environment(env);
            if (f.init != null) exec(f.init, scoped);
            while (f.cond == null || truthy(eval(f.cond, scoped))) {
                try { exec(f.body, scoped); } catch (BreakSignal b) { break; } catch (ContinueSignal c) { /* */ }
                if (f.step != null) eval(f.step, scoped);
            }
            return null;
        }
        if (s instanceof ForOf) {
            ForOf fo = (ForOf) s;
            Object iterable = eval(fo.iter, env);
            Iterable<?> it = asIterable(iterable);
            for (Object v : it) {
                Environment scoped = new Environment(env);
                scoped.define(fo.name, v);
                try { exec(fo.body, scoped); } catch (BreakSignal b) { return null; } catch (ContinueSignal c) { /* */ }
            }
            return null;
        }
        if (s instanceof Return)   throw new ReturnSignal(((Return) s).e == null ? null : eval(((Return) s).e, env));
        if (s instanceof Break)    throw new BreakSignal();
        if (s instanceof Continue) throw new ContinueSignal();
        if (s instanceof FunDecl)  { FunDecl fd = (FunDecl) s; env.define(fd.fun.name, new UserFunction(fd.fun, env)); return null; }
        if (s instanceof Throw)    throw new ThrowSignal(eval(((Throw) s).e, env));
        if (s instanceof Try) {
            Try t = (Try) s;
            try {
                exec(t.tryB, env);
            } catch (ThrowSignal th) {
                if (t.catchB != null) {
                    Environment scoped = new Environment(env);
                    if (t.errName != null) scoped.define(t.errName, th.value);
                    exec(t.catchB, scoped);
                } else if (t.finallyB == null) {
                    throw th;
                }
            } catch (ScriptError se) {
                if (t.catchB != null) {
                    Environment scoped = new Environment(env);
                    if (t.errName != null) scoped.define(t.errName, se.getMessage());
                    exec(t.catchB, scoped);
                } else if (t.finallyB == null) {
                    throw se;
                }
            } finally {
                if (t.finallyB != null) exec(t.finallyB, env);
            }
            return null;
        }
        return null;
    }

    private Object eval(Expr e, Environment env) {
        if (e instanceof Lit) return ((Lit) e).v;
        if (e instanceof Var) return env.get(((Var) e).n, e.line());
        if (e instanceof Bin) {
            Bin b = (Bin) e;
            Object l = eval(b.a, env), r = eval(b.b, env);
            return applyBinary(b.op, l, r, b.l);
        }
        if (e instanceof Un) {
            Un u = (Un) e;
            return applyUnary(u, env);
        }
        if (e instanceof Logical) {
            Logical lg = (Logical) e;
            Object l = eval(lg.a, env);
            if (lg.op.equals("&&")) return truthy(l) ? eval(lg.b, env) : l;
            return truthy(l) ? l : eval(lg.b, env);
        }
        if (e instanceof Cond) {
            Cond c = (Cond) e;
            return truthy(eval(c.c, env)) ? eval(c.a, env) : eval(c.b, env);
        }
        if (e instanceof Assign) {
            Assign a = (Assign) e;
            Object v = eval(a.value, env);
            return assignTo(a.target, a.op, v, env);
        }
        if (e instanceof Call) {
            Call c = (Call) e;
            Object callee = eval(c.callee, env);
            Object[] args = new Object[c.args.size()];
            for (int i = 0; i < args.length; i++) args[i] = eval(c.args.get(i), env);
            if (callee instanceof Callable) return ((Callable) callee).call(this, args);
            if (callee instanceof Function) {
                @SuppressWarnings("unchecked")
                Function<Object[], Object> fn = (Function<Object[], Object>) callee;
                return fn.apply(args);
            }
            throw new ScriptError("Not a function: " + stringify(callee), c.l);
        }
        if (e instanceof Member) {
            Member m = (Member) e;
            Object o = eval(m.obj, env);
            return memberGet(o, m.name, m.l);
        }
        if (e instanceof Index) {
            Index ix = (Index) e;
            Object o = eval(ix.obj, env);
            Object k = eval(ix.idx, env);
            return indexGet(o, k, ix.l);
        }
        if (e instanceof Arr) {
            Arr a = (Arr) e;
            List<Object> list = new ArrayList<>(a.items.size());
            for (Expr it : a.items) list.add(eval(it, env));
            return list;
        }
        if (e instanceof Obj) {
            Obj o = (Obj) e;
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i < o.keys.size(); i++) map.put(o.keys.get(i), eval(o.vals.get(i), env));
            return map;
        }
        if (e instanceof Fun) {
            Fun f = (Fun) e;
            UserFunction uf = new UserFunction(f, env);
            if (!f.arrow && f.name != null) env.define(f.name, uf);
            return uf;
        }
        throw new ScriptError("Unknown expression node", e.line());
    }

    private Object applyUnary(Un u, Environment env) {
        if (u.op.equals("typeof")) return typeName(eval(u.e, env));
        if (u.op.equals("!")) return !truthy(eval(u.e, env));
        if (u.op.equals("-")) return -toNumber(eval(u.e, env));
        if (u.op.equals("+")) return toNumber(eval(u.e, env));
        if (u.op.equals("++") || u.op.equals("--")) {
            double delta = u.op.equals("++") ? 1 : -1;
            Object cur = eval(u.e, env);
            double n = toNumber(cur);
            double newVal = n + delta;
            assignTo(u.e, "=", newVal, env);
            return u.prefix ? newVal : n;
        }
        throw new ScriptError("Unsupported unary operator: " + u.op, u.l);
    }

    private Object applyBinary(String op, Object l, Object r, int line) {
        switch (op) {
            case "+":
                if (l instanceof String || r instanceof String) return stringify(l) + stringify(r);
                return toNumber(l) + toNumber(r);
            case "-": return toNumber(l) - toNumber(r);
            case "*": return toNumber(l) * toNumber(r);
            case "/": {
                double rn = toNumber(r);
                if (rn == 0) return Double.POSITIVE_INFINITY;
                return toNumber(l) / rn;
            }
            case "%": {
                double rn = toNumber(r);
                if (rn == 0) return Double.NaN;
                return toNumber(l) % rn;
            }
            case "==":  return looseEquals(l, r);
            case "!=":  return !looseEquals(l, r);
            case "===": return strictEquals(l, r);
            case "!==": return !strictEquals(l, r);
            case "<":   return compare(l, r) < 0;
            case ">":   return compare(l, r) > 0;
            case "<=":  return compare(l, r) <= 0;
            case ">=":  return compare(l, r) >= 0;
        }
        throw new ScriptError("Unsupported binary operator: " + op, line);
    }

    @SuppressWarnings("unchecked")
    private Object assignTo(Expr target, String op, Object value, Environment env) {
        if (target instanceof Var) {
            String name = ((Var) target).n;
            Object newVal = applyAssign(op, env.has(name) ? env.get(name, target.line()) : null, value);
            if (env.has(name)) env.set(name, newVal, target.line());
            else env.define(name, newVal);
            return newVal;
        }
        if (target instanceof Member) {
            Member m = (Member) target;
            Object o = eval(m.obj, env);
            Object cur = memberGet(o, m.name, m.l);
            Object newVal = applyAssign(op, cur, value);
            if (o instanceof Map) ((Map<String, Object>) o).put(m.name, newVal);
            else throw new ScriptError("Cannot assign to property of non-object", m.l);
            return newVal;
        }
        if (target instanceof Index) {
            Index ix = (Index) target;
            Object o = eval(ix.obj, env);
            Object k = eval(ix.idx, env);
            Object cur = indexGet(o, k, ix.l);
            Object newVal = applyAssign(op, cur, value);
            if (o instanceof List) {
                List<Object> list = (List<Object>) o;
                int i = (int) toNumber(k);
                while (list.size() <= i) list.add(null);
                list.set(i, newVal);
            } else if (o instanceof Map) {
                ((Map<Object, Object>) o).put(k, newVal);
            } else throw new ScriptError("Cannot index assign to " + typeName(o), ix.l);
            return newVal;
        }
        throw new ScriptError("Invalid assignment target", target.line());
    }

    private static Object applyAssign(String op, Object cur, Object v) {
        switch (op) {
            case "=":  return v;
            case "+=": if (cur instanceof String || v instanceof String) return stringify(cur) + stringify(v);
                       return toNumber(cur) + toNumber(v);
            case "-=": return toNumber(cur) - toNumber(v);
            case "*=": return toNumber(cur) * toNumber(v);
            case "/=": double rn = toNumber(v); return rn == 0 ? Double.POSITIVE_INFINITY : toNumber(cur) / rn;
            default:   return v;
        }
    }

    @SuppressWarnings("unchecked")
    private Object memberGet(Object o, String name, int line) {
        if (o == null) throw new ScriptError("Cannot read property '" + name + "' of null", line);
        if (o instanceof Map) {
            Map<String, Object> m = (Map<String, Object>) o;
            if (m.containsKey(name)) return m.get(name);
            return null;
        }
        if (o instanceof List) {
            List<Object> list = (List<Object>) o;
            switch (name) {
                case "length": return list.size();
                case "push":   return (Callable) (i, args) -> { for (Object v : args) list.add(v); return list.size(); };
                case "pop":    return (Callable) (i, args) -> list.isEmpty() ? null : list.remove(list.size() - 1);
                case "shift":  return (Callable) (i, args) -> list.isEmpty() ? null : list.remove(0);
                case "join":   return (Callable) (i, args) -> {
                    String sep = args.length > 0 ? stringify(args[0]) : ",";
                    StringBuilder sb = new StringBuilder();
                    for (int j = 0; j < list.size(); j++) { if (j>0) sb.append(sep); sb.append(stringify(list.get(j))); }
                    return sb.toString();
                };
                case "indexOf": return (Callable) (i, args) -> {
                    if (args.length == 0) return -1;
                    for (int j = 0; j < list.size(); j++) if (looseEquals(list.get(j), args[0])) return j;
                    return -1;
                };
                case "slice": return (Callable) (i, args) -> {
                    int from = args.length > 0 ? (int) toNumber(args[0]) : 0;
                    int to   = args.length > 1 ? (int) toNumber(args[1]) : list.size();
                    if (from < 0) from = Math.max(0, list.size() + from);
                    if (to   < 0) to   = Math.max(0, list.size() + to);
                    from = Math.min(from, list.size()); to = Math.min(to, list.size());
                    if (to < from) to = from;
                    return new ArrayList<>(list.subList(from, to));
                };
                case "map": return (Callable) (i, args) -> {
                    if (args.length == 0 || !(args[0] instanceof Callable)) return new ArrayList<>(list);
                    Callable fn = (Callable) args[0];
                    List<Object> out = new ArrayList<>(list.size());
                    for (int j = 0; j < list.size(); j++) out.add(fn.call(this, new Object[]{list.get(j), j}));
                    return out;
                };
                case "filter": return (Callable) (i, args) -> {
                    if (args.length == 0 || !(args[0] instanceof Callable)) return new ArrayList<>(list);
                    Callable fn = (Callable) args[0];
                    List<Object> out = new ArrayList<>();
                    for (int j = 0; j < list.size(); j++) if (truthy(fn.call(this, new Object[]{list.get(j), j}))) out.add(list.get(j));
                    return out;
                };
                case "forEach": return (Callable) (i, args) -> {
                    if (args.length == 0 || !(args[0] instanceof Callable)) return null;
                    Callable fn = (Callable) args[0];
                    for (int j = 0; j < list.size(); j++) fn.call(this, new Object[]{list.get(j), j});
                    return null;
                };
                case "reduce": return (Callable) (i, args) -> {
                    if (args.length == 0 || !(args[0] instanceof Callable)) return null;
                    Callable fn = (Callable) args[0];
                    Object acc = args.length > 1 ? args[1] : (list.isEmpty() ? null : list.get(0));
                    int start = args.length > 1 ? 0 : 1;
                    for (int j = start; j < list.size(); j++) acc = fn.call(this, new Object[]{acc, list.get(j), j});
                    return acc;
                };
            }
            return null;
        }
        if (o instanceof String) {
            String s = (String) o;
            switch (name) {
                case "length":      return s.length();
                case "toUpperCase": return (Callable) (i, args) -> s.toUpperCase();
                case "toLowerCase": return (Callable) (i, args) -> s.toLowerCase();
                case "trim":        return (Callable) (i, args) -> s.trim();
                case "split":       return (Callable) (i, args) -> {
                    String sep = args.length > 0 ? stringify(args[0]) : "";
                    String[] parts = sep.isEmpty() ? s.split("") : s.split(java.util.regex.Pattern.quote(sep));
                    return new ArrayList<>(Arrays.asList((Object[]) parts));
                };
                case "indexOf":     return (Callable) (i, args) -> args.length == 0 ? -1 : s.indexOf(stringify(args[0]));
                case "replace":     return (Callable) (i, args) -> args.length < 2 ? s : s.replace(stringify(args[0]), stringify(args[1]));
                case "substring":   return (Callable) (i, args) -> {
                    int from = args.length > 0 ? (int) toNumber(args[0]) : 0;
                    int to   = args.length > 1 ? (int) toNumber(args[1]) : s.length();
                    from = Math.max(0, Math.min(from, s.length()));
                    to   = Math.max(from, Math.min(to, s.length()));
                    return s.substring(from, to);
                };
                case "startsWith":  return (Callable) (i, args) -> args.length > 0 && s.startsWith(stringify(args[0]));
                case "endsWith":    return (Callable) (i, args) -> args.length > 0 && s.endsWith(stringify(args[0]));
                case "includes":    return (Callable) (i, args) -> args.length > 0 && s.contains(stringify(args[0]));
            }
            return null;
        }
        // Reflective fallback for host objects such as nodes and ports.
        try {
            java.lang.reflect.Field fld = o.getClass().getField(name);
            return fld.get(o);
        } catch (Exception ignore) { }
        try {
            String capN = "get" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
            java.lang.reflect.Method mth = o.getClass().getMethod(capN);
            return mth.invoke(o);
        } catch (Exception ignore) { }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Object indexGet(Object o, Object k, int line) {
        if (o == null) throw new ScriptError("Cannot index null", line);
        if (o instanceof List) {
            List<Object> list = (List<Object>) o;
            int i = (int) toNumber(k);
            if (i < 0) i += list.size();
            if (i < 0 || i >= list.size()) return null;
            return list.get(i);
        }
        if (o instanceof Map)        return ((Map<Object, Object>) o).get(k instanceof Number ? k : stringify(k));
        if (o instanceof Object[])   { int i = (int) toNumber(k); Object[] arr = (Object[]) o; if (i < 0 || i >= arr.length) return null; return arr[i]; }
        if (o instanceof String)     { int i = (int) toNumber(k); String s = (String) o; if (i < 0 || i >= s.length()) return null; return String.valueOf(s.charAt(i)); }
        return memberGet(o, stringify(k), line);
    }

    // ===========================================================
    // Coercion helpers
    // ===========================================================

    private static Iterable<?> asIterable(Object v) {
        if (v == null) return java.util.Collections.emptyList();
        if (v instanceof Iterable) return (Iterable<?>) v;
        if (v instanceof Object[]) return Arrays.asList((Object[]) v);
        if (v instanceof Map)      return ((Map<?, ?>) v).keySet();
        if (v instanceof String) {
            List<String> chars = new ArrayList<>();
            for (char c : ((String) v).toCharArray()) chars.add(String.valueOf(c));
            return chars;
        }
        throw new ScriptError("Value is not iterable: " + typeName(v), -1);
    }

    private static boolean truthy(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number)  return ((Number) v).doubleValue() != 0;
        if (v instanceof String)  return !((String) v).isEmpty();
        if (v instanceof Collection) return !((Collection<?>) v).isEmpty();
        if (v instanceof Map) return !((Map<?, ?>) v).isEmpty();
        return true;
    }

    private static double toNumber(Object v) {
        if (v == null) return 0;
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof Boolean) return (Boolean) v ? 1 : 0;
        if (v instanceof String) {
            String s = ((String) v).trim();
            if (s.isEmpty()) return 0;
            try { return Double.parseDouble(s); } catch (NumberFormatException e) { return Double.NaN; }
        }
        return Double.NaN;
    }

    private static boolean strictEquals(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        if (a instanceof Number && b instanceof Number) return ((Number) a).doubleValue() == ((Number) b).doubleValue();
        if (a.getClass() != b.getClass()) return false;
        return a.equals(b);
    }

    private static boolean looseEquals(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        if (a instanceof Number || b instanceof Number) {
            double da = toNumber(a), db = toNumber(b);
            if (Double.isNaN(da) || Double.isNaN(db)) return false;
            return da == db;
        }
        return a.equals(b);
    }

    @SuppressWarnings({"rawtypes","unchecked"})
    private static int compare(Object a, Object b) {
        if (a instanceof Number || b instanceof Number) return Double.compare(toNumber(a), toNumber(b));
        if (a instanceof Comparable && b instanceof Comparable && a.getClass() == b.getClass()) {
            return ((Comparable) a).compareTo(b);
        }
        return stringify(a).compareTo(stringify(b));
    }

    private static String typeName(Object v) {
        if (v == null) return "null";
        if (v instanceof Boolean) return "boolean";
        if (v instanceof Number)  return "number";
        if (v instanceof String)  return "string";
        if (v instanceof List || v instanceof Object[]) return "array";
        if (v instanceof Map)     return "object";
        if (v instanceof Callable || v instanceof Function) return "function";
        return v.getClass().getSimpleName();
    }

    private static String stringify(Object v) {
        if (v == null) return "null";
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (d == (long) d && !Double.isInfinite(d)) return Long.toString((long) d);
            return Double.toString(d);
        }
        if (v instanceof Object[]) return Arrays.deepToString((Object[]) v);
        if (v instanceof List) {
            StringBuilder sb = new StringBuilder("[");
            List<?> list = (List<?>) v;
            for (int i = 0; i < list.size(); i++) { if (i>0) sb.append(", "); sb.append(stringify(list.get(i))); }
            return sb.append(']').toString();
        }
        if (v instanceof Map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                if (!first) sb.append(", ");
                sb.append(e.getKey()).append(": ").append(stringify(e.getValue()));
                first = false;
            }
            return sb.append('}').toString();
        }
        return String.valueOf(v);
    }
}
