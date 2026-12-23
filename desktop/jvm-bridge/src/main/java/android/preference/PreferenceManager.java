package android.preference;

import android.content.Context;
import android.content.SharedPreferences;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

public class PreferenceManager {
    private static final ConcurrentHashMap<String, JsonSharedPreferences> STORES = new ConcurrentHashMap<>();

    public static SharedPreferences getDefaultSharedPreferences(Context context) {
        return getSharedPreferences(context, "default_prefs");
    }

    public static SharedPreferences getSharedPreferences(Context context, String name) {
        File dir = new File(context.getFilesDir(), "prefs");
        dir.mkdirs();
        String safe = name.replaceAll("[^a-zA-Z0-9._-]", "_");
        File file = new File(dir, safe + ".json");
        return STORES.computeIfAbsent(file.getAbsolutePath(), k -> new JsonSharedPreferences(file));
    }

    static class JsonSharedPreferences implements SharedPreferences {
        private static final Gson GSON = new Gson();
        private final File file;
        private final Map<String, Object> data = new ConcurrentHashMap<>();
        private final Set<OnSharedPreferenceChangeListener> listeners = new CopyOnWriteArraySet<>();

        JsonSharedPreferences(File file) {
            this.file = file;
            load();
        }

        private synchronized void load() {
            if (!file.exists()) return;
            try (FileReader r = new FileReader(file, StandardCharsets.UTF_8)) {
                Type type = new TypeToken<Map<String, Object>>() {}.getType();
                Map<String, Object> loaded = GSON.fromJson(r, type);
                if (loaded != null) data.putAll(loaded);
            } catch (Exception ignored) {
            }
        }

        private synchronized boolean save() {
            try {
                File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
                try (FileWriter w = new FileWriter(tmp, StandardCharsets.UTF_8)) {
                    GSON.toJson(data, w);
                }
                if (file.exists()) file.delete();
                return tmp.renameTo(file);
            } catch (Exception e) {
                return false;
            }
        }

        @Override public Map<String, ?> getAll() { return new HashMap<>(data); }
        @Override public String getString(String key, String defValue) {
            Object v = data.get(key);
            return v instanceof String ? (String) v : defValue;
        }
        @Override public Set<String> getStringSet(String key, Set<String> defValues) {
            Object v = data.get(key);
            if (v instanceof Collection<?>) {
                Set<String> s = new LinkedHashSet<>();
                for (Object item : (Collection<?>) v) {
                    if (item != null) s.add(item.toString());
                }
                return s;
            }
            return defValues;
        }
        @Override public int getInt(String key, int defValue) {
            Object v = data.get(key);
            return v instanceof Number ? ((Number) v).intValue() : defValue;
        }
        @Override public long getLong(String key, long defValue) {
            Object v = data.get(key);
            return v instanceof Number ? ((Number) v).longValue() : defValue;
        }
        @Override public float getFloat(String key, float defValue) {
            Object v = data.get(key);
            return v instanceof Number ? ((Number) v).floatValue() : defValue;
        }
        @Override public boolean getBoolean(String key, boolean defValue) {
            Object v = data.get(key);
            return v instanceof Boolean ? (Boolean) v : defValue;
        }
        @Override public boolean contains(String key) { return data.containsKey(key); }
        @Override public Editor edit() { return new EditorImpl(); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {
            if (l != null) listeners.add(l);
        }
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {
            if (l != null) listeners.remove(l);
        }

        private class EditorImpl implements Editor {
            private final Map<String, Object> pending = new HashMap<>();
            private final Set<String> removals = new HashSet<>();
            private boolean clearAll = false;

            @Override public Editor putString(String key, String value) {
                if (value == null) removals.add(key); else pending.put(key, value);
                return this;
            }
            @Override public Editor putStringSet(String key, Set<String> values) {
                if (values == null) removals.add(key); else pending.put(key, new ArrayList<>(values));
                return this;
            }
            @Override public Editor putInt(String key, int value) { pending.put(key, value); return this; }
            @Override public Editor putLong(String key, long value) { pending.put(key, value); return this; }
            @Override public Editor putFloat(String key, float value) { pending.put(key, value); return this; }
            @Override public Editor putBoolean(String key, boolean value) { pending.put(key, value); return this; }
            @Override public Editor remove(String key) { removals.add(key); pending.remove(key); return this; }
            @Override public Editor clear() { clearAll = true; pending.clear(); return this; }
            @Override public boolean commit() {
                List<String> changed = new ArrayList<>();
                if (clearAll) data.clear();
                for (String k : removals) { data.remove(k); changed.add(k); }
                for (Map.Entry<String, Object> e : pending.entrySet()) {
                    data.put(e.getKey(), e.getValue());
                    changed.add(e.getKey());
                }
                boolean ok = save();
                for (String k : changed) {
                    for (OnSharedPreferenceChangeListener l : listeners) {
                        l.onSharedPreferenceChanged(JsonSharedPreferences.this, k);
                    }
                }
                return ok;
            }
            @Override public void apply() { commit(); }
        }
    }
}
