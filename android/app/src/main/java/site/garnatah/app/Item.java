package site.garnatah.app;

import org.json.JSONObject;

/** A file or folder as the server lists it. */
public final class Item {
    public final boolean folder;
    public final long id;
    public final String name;
    public final long size;
    public final String mime;
    public final long created;
    public final boolean starred;
    public final boolean shared;
    public final boolean thumb;
    public final boolean trashed;

    Item(JSONObject o, boolean folder) {
        this.folder = folder;
        id = o.optLong("id");
        name = o.optString("name", "untitled");
        size = o.optLong("size", 0);
        mime = o.optString("mime", folder ? "" : "application/octet-stream");
        created = o.optLong("created_at", 0);
        starred = o.optInt("starred", 0) == 1 || o.optBoolean("starred", false);
        shared = !o.isNull("share_token") && o.has("share_token");
        thumb = o.optBoolean("thumb", false);
        trashed = o.has("trashed_at") && !o.isNull("trashed_at");
    }

    public String kind() {
        if (folder) return "folder";
        String m = mime == null ? "" : mime;
        String n = name.toLowerCase();
        if (m.startsWith("image/")) return "image";
        if (m.startsWith("video/")) return "video";
        if (m.startsWith("audio/")) return "music";
        if (m.equals("application/pdf") || m.startsWith("text/") || m.contains("document") || m.contains("sheet")
                || m.contains("presentation") || m.contains("msword") || m.contains("excel") || m.contains("powerpoint")) return "doc";
        if (m.contains("zip") || m.contains("rar") || m.contains("7z") || m.contains("tar") || n.endsWith(".zip")) return "archive";
        return "file";
    }
}
