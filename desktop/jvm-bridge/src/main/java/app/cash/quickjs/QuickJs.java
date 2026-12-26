package app.cash.quickjs;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.Undefined;
import java.io.Closeable;

/**
 * Pure-JVM QuickJS compatibility shim backed by Mozilla Rhino 1.8.0 (MPL-2.0)
 * in interpreted mode (-1) so extensions that evaluate lightweight JS locally
 * work without native Android libquickjs.so binaries.
 */
public final class QuickJs implements Closeable {
    private boolean closed = false;

    private QuickJs() {}

    public static QuickJs create() {
        return new QuickJs();
    }

    public Object evaluate(String script) {
        return evaluate(script, "?");
    }

    public Object evaluate(String script, String fileName) {
        if (closed) throw new IllegalStateException("QuickJs instance is closed");
        Context cx = Context.enter();
        try {
            cx.setOptimizationLevel(-1);
            Scriptable scope = cx.initStandardObjects();
            Object res = cx.evaluateString(scope, script == null ? "" : script, fileName == null ? "?" : fileName, 1, null);
            if (res == null || res instanceof Undefined) return null;
            if (res instanceof Boolean || res instanceof Number || res instanceof String) return res;
            return Context.toString(res);
        } catch (Throwable t) {
            throw new QuickJsException(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName(), t);
        } finally {
            Context.exit();
        }
    }

    @Override
    public void close() {
        closed = true;
    }
}
