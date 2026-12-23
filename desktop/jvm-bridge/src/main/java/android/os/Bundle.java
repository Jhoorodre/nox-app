package android.os;

public class Bundle extends BaseBundle {
    public Bundle() { super(); }

    public Bundle(Bundle b) {
        super();
        if (b != null) this.map.putAll(b.map);
    }

    public Bundle getBundle(String key) {
        Object v = map.get(key);
        return v instanceof Bundle ? (Bundle) v : null;
    }

    public void putBundle(String key, Bundle value) { map.put(key, value); }

    public void putAll(Bundle bundle) {
        if (bundle != null) this.map.putAll(bundle.map);
    }
}
