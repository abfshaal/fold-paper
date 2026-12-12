package dev.foldlauncher;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Saved cell rectangles. Empty cells remain empty; moves never silently cover another item. */
final class HomeLayout {
    record Cell(int x,int y,int width,int height) {}
    final int columns;
    private final Map<String,Cell> cells=new LinkedHashMap<>();
    HomeLayout(int columns) { this.columns=columns; }
    static HomeLayout read(int columns,String saved) {
        HomeLayout layout=new HomeLayout(columns);
        for(String line:saved.split(";")) {
            try {
                String[] fields=line.split(":"); if(fields.length!=5) continue;
                String key=new String(Base64.getUrlDecoder().decode(fields[0]),StandardCharsets.UTF_8);
                Cell cell=new Cell(Integer.parseInt(fields[1]),Integer.parseInt(fields[2]),Integer.parseInt(fields[3]),Integer.parseInt(fields[4]));
                if(!key.isEmpty() && layout.canPlace(key,cell)) layout.cells.put(key,cell);
            } catch(IllegalArgumentException ignored) { /* Keep valid entries when one saved entry is corrupt. */ }
        }
        return layout;
    }
    String save() {
        StringBuilder out=new StringBuilder();
        cells.forEach((key,c)->out.append(Base64.getUrlEncoder().withoutPadding().encodeToString(key.getBytes(StandardCharsets.UTF_8)))
                .append(':').append(c.x()).append(':').append(c.y()).append(':').append(c.width()).append(':').append(c.height()).append(';'));
        return out.toString();
    }
    Cell get(String key) { return cells.get(key); }
    Map<String,Cell> entries() { return Map.copyOf(cells); }
    void retain(Set<String> keys) { cells.keySet().retainAll(keys); }
    void remove(String key) { cells.remove(key); }
    int rows() { int rows=0;for(Cell c:cells.values()) rows=Math.max(rows,c.y()+c.height());return rows; }
    boolean canPlace(String key,Cell candidate) {
        if(candidate.x()<0 || candidate.y()<0 || candidate.width()<1 || candidate.height()<1 || candidate.x()+candidate.width()>columns || candidate.y()+candidate.height()>256) return false;
        for(var entry:cells.entrySet()) {
            if(entry.getKey().equals(key)) continue; Cell c=entry.getValue();
            if(candidate.x()<c.x()+c.width() && candidate.x()+candidate.width()>c.x() && candidate.y()<c.y()+c.height() && candidate.y()+candidate.height()>c.y()) return false;
        }
        return true;
    }
    boolean place(String key,Cell cell) {
        if(!canPlace(key,cell)) return false; cells.put(key,cell);return true;
    }
    void ensure(String key,int width,int height,int from,int to) {
        if(cells.containsKey(key)) return;
        width=Math.min(width,to-from);height=Math.min(height,32);
        for(int y=0;y+height<=256;y++) for(int x=from;x+width<=to;x++) {
            Cell c=new Cell(x,y,width,height);if(place(key,c)) return;
        }
    }
    boolean move(String key,int x,int y) {
        Cell old=get(key);if(old==null) return false;
        Cell next=new Cell(x,y,old.width(),old.height());
        if(place(key,next)) return true;
        // Dragging an icon onto another icon swaps their positions.
        if(old.width()==1 && old.height()==1) for(var entry:cells.entrySet()) {
            Cell c=entry.getValue();
            if(!entry.getKey().equals(key) && c.equals(next)) {
                String other=entry.getKey();cells.remove(other);
                if(place(key,next)) { cells.put(other,old);return true; }
                cells.put(other,c);break;
            }
        }
        return false;
    }
}
