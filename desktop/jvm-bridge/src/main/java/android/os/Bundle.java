package android.os;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

public class Bundle implements Serializable {
    private final Map<String, Object> map = new HashMap<>();
    public String getString(String key) {
        Object v = map.get(key);
        return v instanceof String ? (String) v : null;
    }
    public void putString(String key, String value) { map.put(key, value); }
    public boolean getBoolean(String key, boolean def) {
        Object v = map.get(key);
        return v instanceof Boolean ? (Boolean) v : def;
    }
    public int getInt(String key, int def) {
        Object v = map.get(key);
        return v instanceof Integer ? (Integer) v : def;
    }
    public boolean containsKey(String key) { return map.containsKey(key); }
}
