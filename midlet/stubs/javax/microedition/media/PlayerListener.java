package javax.microedition.media;

public interface PlayerListener {
    String ERROR = "error";
    String END_OF_MEDIA = "endOfMedia";
    String STARTED = "started";
    String STOPPED = "stopped";
    String STOPPED_AT_TIME = "stoppedAtTime";
    String BUFFERING_STARTED = "bufferingStarted";
    String BUFFERING_STOPPED = "bufferingStopped";
    String RECORD_ERROR = "recordError";
    String RECORD_STARTED = "recordStarted";
    String RECORD_STOPPED = "recordStopped";
    String SIZE_CHANGED = "sizeChanged";
    String VOLUME_CHANGED = "volumeChanged";
    String DEVICE_AVAILABLE = "deviceAvailable";
    String DEVICE_UNAVAILABLE = "deviceUnavailable";
    String DURATION_UPDATED = "durationUpdated";
    String CLOSED = "closed";
    void playerUpdate(Player player, String event, Object eventData);
}
