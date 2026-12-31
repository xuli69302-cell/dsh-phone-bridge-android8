package com.dsh.phonebridge27;

import android.util.Base64;
import java.io.File;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

final class FileOps {
    private FileOps() {}

    private static File check(File f) throws CmdException {
        String abs = f.getAbsolutePath();
        if (!abs.startsWith("/sdcard") && !abs.startsWith("/storage/emulated/0")
                && !abs.startsWith("/data/local/tmp")) {
            throw new CmdException("FORBIDDEN_PATH", "只允许访问 /sdcard 或应用私有目录");
        }
        return f;
    }

    static JSONObject stat(String path) throws CmdException {
        File f = check(new File(path));
        if (!f.exists()) throw new CmdException("NOT_FOUND", "文件不存在: " + path);
        try {
            JSONObject o = new JSONObject();
            o.put("path", f.getAbsolutePath());
            o.put("name", f.getName());
            o.put("isDir", f.isDirectory());
            o.put("size", f.isDirectory() ? 0 : f.length());
            o.put("mtime", f.lastModified());
            o.put("canRead", f.canRead());
            o.put("canWrite", f.canWrite());
            return o;
        } catch (Exception e) {
            throw new CmdException("STAT_ERROR", e.getMessage());
        }
    }

    static JSONObject list(String path, int maxEntries) throws CmdException {
        File dir = check(new File(path));
        if (!dir.exists() || !dir.isDirectory()) {
            throw new CmdException("NOT_FOUND", "目录不存在: " + path);
        }
        File[] files = dir.listFiles();
        if (files == null) throw new CmdException("PERMISSION_DENIED", "读不到目录: " + path);
                Arrays.sort(files, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });
        int cap = Math.max(1, Math.min(5000, maxEntries));
        JSONArray arr = new JSONArray();
        try {
            for (int i = 0; i < files.length && arr.length() < cap; i++) {
                File f = files[i];
                JSONObject o = new JSONObject();
                o.put("name", f.getName());
                o.put("path", f.getAbsolutePath());
                o.put("isDir", f.isDirectory());
                o.put("size", f.isDirectory() ? 0 : f.length());
                o.put("mtime", f.lastModified());
                o.put("canRead", f.canRead());
                o.put("canWrite", f.canWrite());
                arr.put(o);
            }
            return new JSONObject().put("entries", arr);
        } catch (Exception e) {
            throw new CmdException("LIST_ERROR", e.getMessage());
        }
    }

    static JSONObject read(String path, long offset, int length, int maxChars, boolean base64)
            throws CmdException {
        File f = check(new File(path));
        if (!f.exists() || !f.isFile()) throw new CmdException("NOT_FOUND", "文件不存在: " + path);
        if (offset < 0 || length < 0 || length > 4194304) {
            throw new CmdException("BAD_ARGS", "offset/length 越界");
        }
        int len = length == 0 ? 524288 : length;
        try {
            FileInputStream in = new FileInputStream(f);
            byte[] all = new byte[(int) Math.min(f.length(), Integer.MAX_VALUE)];
            int off = 0;
            while (off < all.length) {
                int r = in.read(all, off, all.length - off);
                if (r < 0) break;
                off += r;
            }
            in.close();
            int start = (int) Math.min(offset, all.length);
            int end = (int) Math.min(start + len, all.length);
            byte[] slice = Arrays.copyOfRange(all, start, end);
            JSONObject o = new JSONObject();
            o.put("path", f.getAbsolutePath());
            o.put("size", f.length());
            if (base64) {
                o.put("base64", Base64.encodeToString(slice, Base64.NO_WRAP));
            } else {
                String s = new String(slice, StandardCharsets.UTF_8);
                int cap = Math.max(1, Math.min(200000, maxChars));
                o.put("truncated", s.length() > cap);
                o.put("text", s.substring(0, Math.min(s.length(), cap)));
            }
            return o;
        } catch (Exception e) {
            throw new CmdException("READ_ERROR", e.getMessage());
        }
    }

    static JSONObject write(String path, String text, String dataB64, long offset, boolean truncate)
            throws CmdException {
        File f = check(new File(path));
        byte[] data;
        if (dataB64 != null && dataB64.length() > 0) {
            try {
                data = Base64.decode(dataB64, Base64.DEFAULT);
            } catch (Exception e) {
                throw new CmdException("BAD_BASE64", "dataB64 解码失败");
            }
        } else if (text != null) {
            data = text.getBytes(StandardCharsets.UTF_8);
        } else {
            throw new CmdException("BAD_ARGS", "text 或 dataB64 必须给一个");
        }
        File parent = f.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new CmdException("MKDIR_FAILED", "建父目录失败: " + parent.getAbsolutePath());
        }
        try {
            RandomAccessFile raf = new RandomAccessFile(f, "rw");
            try {
                if (truncate) raf.setLength(0);
                raf.seek(Math.max(0, offset));
                raf.write(data);
            } finally {
                raf.close();
            }
            return stat(path);
        } catch (Exception e) {
            throw new CmdException("WRITE_ERROR", e.getMessage());
        }
    }

    static JSONObject mkdir(String path) throws CmdException {
        File f = check(new File(path));
        if (f.exists() && f.isDirectory()) return stat(path);
        if (!f.mkdirs()) throw new CmdException("MKDIR_FAILED", "创建目录失败: " + path);
        return stat(path);
    }

    static JSONObject rm(String path, boolean recursive) throws CmdException {
        File f = check(new File(path));
        if (!f.exists()) throw new CmdException("NOT_FOUND", "文件不存在: " + path);
        if (f.isDirectory() && !recursive) {
            throw new CmdException("IS_DIRECTORY", "删目录需要 recursive: true");
        }
        if (!deleteRec(f)) throw new CmdException("RM_FAILED", "删除失败: " + path);
        try { return new JSONObject().put("ok", true).put("path", path); }
        catch (Exception e) { return new JSONObject(); }
    }

    private static boolean deleteRec(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) if (!deleteRec(k)) return false;
            }
        }
        return f.delete();
    }
}