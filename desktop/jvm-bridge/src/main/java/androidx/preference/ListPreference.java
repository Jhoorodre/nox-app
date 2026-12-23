package androidx.preference;

import android.content.Context;

public class ListPreference extends Preference {
    private CharSequence[] entries;
    private CharSequence[] entryValues;
    private String value;
    public ListPreference(Context context) { super(context); }
    public CharSequence[] getEntries() { return entries; }
    public void setEntries(CharSequence[] entries) { this.entries = entries; }
    public CharSequence[] getEntryValues() { return entryValues; }
    public void setEntryValues(CharSequence[] entryValues) { this.entryValues = entryValues; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
}
