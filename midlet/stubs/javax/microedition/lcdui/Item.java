package javax.microedition.lcdui;

public abstract class Item {
    public static final int LAYOUT_DEFAULT = 0;
    public static final int LAYOUT_LEFT = 1;
    public static final int LAYOUT_RIGHT = 2;
    public static final int LAYOUT_CENTER = 3;
    public static final int LAYOUT_NEWLINE_BEFORE = 256;
    public static final int LAYOUT_NEWLINE_AFTER = 512;
    public static final int LAYOUT_SHRINK = 64;
    public static final int LAYOUT_EXPAND = 32;
    public static final int PLAIN = 0;
    public static final int HYPERLINK = 1;
    public static final int BUTTON = 2;

    public String getLabel() { return null; }
    public void setLabel(String label) {}
    public int getLayout() { return 0; }
    public void setLayout(int layout) {}
    public int getMinimumWidth() { return 0; }
    public int getMinimumHeight() { return 0; }
    public int getPreferredWidth() { return 0; }
    public int getPreferredHeight() { return 0; }
    public void setPreferredSize(int width, int height) {}
    public void addCommand(Command cmd) {}
    public void removeCommand(Command cmd) {}
    public void setItemCommandListener(ItemCommandListener l) {}
    public void setDefaultCommand(Command cmd) {}
    public void notifyStateChanged() {}
}
