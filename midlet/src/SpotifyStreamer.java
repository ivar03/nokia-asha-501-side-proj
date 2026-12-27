import javax.microedition.midlet.*;
import javax.microedition.lcdui.*;
import javax.microedition.media.*;
import javax.microedition.media.control.VolumeControl;
import javax.microedition.io.Connector;
import javax.microedition.io.HttpConnection;

public class SpotifyStreamer extends MIDlet
        implements CommandListener, PlayerListener, Runnable {

    private static final String STREAM_URL = "http://192.168.1.32:8000/stream.mp3";

    private Display display;
    private Form form;
    private StringItem statusItem;
    private Command playCmd;
    private Command stopCmd;
    private Command exitCmd;
    private Player player;

    public void startApp() {
        display = Display.getDisplay(this);
        form = new Form("Spotify Player");
        statusItem = new StringItem("Status:", "Ready");
        form.append(statusItem);

        playCmd = new Command("Play", Command.ITEM, 1);
        stopCmd = new Command("Stop", Command.ITEM, 2);
        exitCmd = new Command("Exit", Command.EXIT, 1);
        form.addCommand(playCmd);
        form.addCommand(stopCmd);
        form.addCommand(exitCmd);
        form.setCommandListener(this);
        display.setCurrent(form);
    }

    public void pauseApp() {
        stopPlayer();
    }

    public void destroyApp(boolean unconditional) {
        stopPlayer();
    }

    public void commandAction(Command c, Displayable d) {
        if (c == playCmd) {
            new Thread(this).start();
        } else if (c == stopCmd) {
            stopPlayer();
        } else if (c == exitCmd) {
            destroyApp(true);
            notifyDestroyed();
        }
    }

    public void run() {
        startPlayer();
    }

    public void playerUpdate(Player p, String event, Object eventData) {
        if ("error".equals(event)) {
            statusItem.setText("Error: " + eventData);
        } else if ("started".equals(event)) {
            statusItem.setText("Playing");
        } else if ("endOfMedia".equals(event)) {
            statusItem.setText("Stream ended");
        } else if ("bufferingStarted".equals(event)) {
            statusItem.setText("Buffering...");
        } else if ("bufferingStopped".equals(event)) {
            statusItem.setText("Playing");
        }
    }

    private HttpConnection httpConn;
    private java.io.InputStream httpStream;

    private void startPlayer() {
        stopPlayer();
        try {
            statusItem.setText("Connecting...");
            httpConn = (HttpConnection) Connector.open(STREAM_URL);
            httpConn.setRequestMethod(HttpConnection.GET);
            int rc = httpConn.getResponseCode();
            if (rc != HttpConnection.HTTP_OK) {
                statusItem.setText("HTTP " + rc);
                httpConn.close();
                httpConn = null;
                return;
            }
            httpStream = httpConn.openInputStream();
            player = Manager.createPlayer(httpStream, "audio/mpeg");
            player.addPlayerListener(this);
            player.realize();
            VolumeControl vc = (VolumeControl) player.getControl("VolumeControl");
            if (vc != null) {
                vc.setLevel(100);
            }
            player.prefetch();
            player.start();
        } catch (Exception e) {
            statusItem.setText("Err: " + e.getMessage());
        }
    }

    private void stopPlayer() {
        if (player != null) {
            try { player.stop(); } catch (Exception e) {}
            try { player.deallocate(); } catch (Exception e) {}
            try { player.close(); } catch (Exception e) {}
            player = null;
        }
        if (httpStream != null) {
            try { httpStream.close(); } catch (Exception e) {}
            httpStream = null;
        }
        if (httpConn != null) {
            try { httpConn.close(); } catch (Exception e) {}
            httpConn = null;
        }
        statusItem.setText("Stopped");
    }
}
