package javax.microedition.lcdui;

import javax.microedition.midlet.MIDlet;

public class Display {
    public static Display getDisplay(MIDlet m) { return null; }
    public void setCurrent(Displayable nextDisplayable) {}
    public void setCurrent(Alert alert, Displayable nextDisplayable) {}
    public Displayable getCurrent() { return null; }
    public boolean isColor() { return false; }
    public int numColors() { return 0; }
    public int numAlphaLevels() { return 0; }
    public void callSerially(Runnable r) {}
    public boolean flashBacklight(int duration) { return false; }
    public boolean vibrate(int duration) { return false; }
    public int getBestImageWidth(int imageType) { return 0; }
    public int getBestImageHeight(int imageType) { return 0; }
    public static final int LIST_ELEMENT = 1;
    public static final int CHOICE_GROUP_ELEMENT = 2;
    public static final int ALERT = 3;
    public static final int COLOR_BACKGROUND = 0;
    public static final int COLOR_FOREGROUND = 1;
    public static final int COLOR_HIGHLIGHTED_BACKGROUND = 2;
    public static final int COLOR_HIGHLIGHTED_FOREGROUND = 3;
    public static final int COLOR_BORDER = 4;
    public static final int COLOR_HIGHLIGHTED_BORDER = 5;
    public int getColor(int colorSpecifier) { return 0; }
}
