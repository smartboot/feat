package notes;

public class Reply {
    private final boolean success;
    private final Object data;

    private Reply(boolean success, Object data) {
        this.success = success;
        this.data = data;
    }

    public boolean isSuccess() { return success; }
    public Object getData() { return data; }

    public static Reply result(Object data) {
        return data == null ? status(false) : new Reply(true, data);
    }

    public static Reply status(boolean success) { return new Reply(success, success); }
}
