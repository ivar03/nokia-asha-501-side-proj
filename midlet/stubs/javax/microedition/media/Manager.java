package javax.microedition.media;

import java.io.InputStream;
import java.io.IOException;

public final class Manager {
    public static final String TONE_DEVICE_LOCATOR = "device://tone";
    public static final String MIDI_DEVICE_LOCATOR = "device://midi";

    private Manager() {}

    public static Player createPlayer(String locator) throws IOException, MediaException {
        return null;
    }

    public static Player createPlayer(InputStream stream, String type) throws IOException, MediaException {
        return null;
    }

    public static void playTone(int note, int duration, int volume) throws MediaException {}

    public static String[] getSupportedContentTypes(String protocol) { return new String[0]; }

    public static String[] getSupportedProtocols(String content_type) { return new String[0]; }

    public static TimeBase getSystemTimeBase() { return null; }
}
