package android.content;

public class Intent {
    private final String action;
    public String pkg;
    private final android.os.Bundle items = new android.os.Bundle();

    public Intent(String action) {
        this.action = action;
    }

    public Intent setPackage(String s) {
        pkg = s;
        return this;
    }

    public String getAction() {
        return action;
    }

    public android.os.Bundle getExtras() {
        return items;
    }
}
