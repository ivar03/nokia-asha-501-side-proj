package javax.microedition.lcdui;

public class Form extends Screen {
    public Form(String title) {}
    public int append(Item item) { return 0; }
    public int append(String str) { return 0; }
    public void delete(int itemNum) {}
    public void deleteAll() {}
    public Item get(int itemNum) { return null; }
    public int size() { return 0; }
    public void set(int itemNum, Item item) {}
    public void insert(int itemNum, Item item) {}
}
