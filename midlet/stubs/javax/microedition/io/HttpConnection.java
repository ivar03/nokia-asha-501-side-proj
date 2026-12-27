package javax.microedition.io;
public interface HttpConnection extends ContentConnection {
    String GET = "GET";
    String HEAD = "HEAD";
    String POST = "POST";
    int HTTP_OK = 200;
    int getResponseCode() throws java.io.IOException;
    String getResponseMessage() throws java.io.IOException;
    long getDate() throws java.io.IOException;
    long getExpiration() throws java.io.IOException;
    String getFile();
    String getHeaderField(int n) throws java.io.IOException;
    String getHeaderField(String name) throws java.io.IOException;
    long getHeaderFieldDate(String name, long def) throws java.io.IOException;
    int getHeaderFieldInt(String name, int def) throws java.io.IOException;
    String getHeaderFieldKey(int n) throws java.io.IOException;
    String getHost();
    long getLastModified() throws java.io.IOException;
    int getPort();
    String getProtocol();
    String getQuery();
    String getRef();
    String getRequestMethod();
    String getRequestProperty(String key);
    String getURL();
    void setRequestMethod(String method) throws java.io.IOException;
    void setRequestProperty(String key, String value) throws java.io.IOException;
}
