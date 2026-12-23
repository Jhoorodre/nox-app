package androidx.preference;

import android.content.Context;
import java.util.Collections;
import java.util.Set;

public class MultiSelectListPreference extends Preference {
    private CharSequence[] entries;
    private CharSequence[] entryValues;
    private Set<String> values = Collections.emptySet();
    public MultiSelectListPreference(Context context) { super(context); }
    public CharSequence[] getEntries() { return entries; }
    public void setEntries(CharSequence[] entries) { this.entries = entries; }
    public CharSequence[] getEntryValues() { return entryValues; }
    public void setEntryValues(CharSequence[] entryValues) { this.entryValues = entryValues; }
    public Set<String> getValues() { return values; }
    public void setValues(Set<String> values) { this.values = values; }
}
