package com.tkisor.nekojs.core.node;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;

public final class NekoNodeStats {
    private final BasicFileAttributes attributes;
    private final FileTime changeTime;

    public NekoNodeStats(Path path, boolean followLinks) throws IOException {
        LinkOption[] options = followLinks ? new LinkOption[0] : new LinkOption[]{LinkOption.NOFOLLOW_LINKS};
        this.attributes = Files.readAttributes(path, BasicFileAttributes.class, options);
        this.changeTime = path.getFileSystem().supportedFileAttributeViews().contains("unix")
                ? (FileTime) Files.getAttribute(path, "unix:ctime", options)
                : attributes.lastModifiedTime();
    }

    public boolean isFile() { return attributes.isRegularFile(); }
    public boolean isDirectory() { return attributes.isDirectory(); }
    public boolean isSymbolicLink() { return attributes.isSymbolicLink(); }
    public boolean isOther() { return attributes.isOther(); }

    public long size() { return attributes.size(); }
    public long mtimeMs() { return millis(attributes.lastModifiedTime()); }
    public long ctimeMs() { return millis(changeTime); }
    public long atimeMs() { return millis(attributes.lastAccessTime()); }
    public long birthtimeMs() { return millis(attributes.creationTime()); }

    private static long millis(FileTime time) {
        return time == null ? 0L : time.toMillis();
    }
}
