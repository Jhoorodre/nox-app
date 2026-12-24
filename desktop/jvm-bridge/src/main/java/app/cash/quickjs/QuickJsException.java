package app.cash.quickjs;

public class QuickJsException extends RuntimeException {
    public QuickJsException(String message) { super(message); }
    public QuickJsException(String message, Throwable cause) { super(message, cause); }
}
