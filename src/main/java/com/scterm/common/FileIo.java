package com.scterm.common;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;

/**
 * Small file helpers built on {@code Files.readAllBytes/write} so the shared
 * core also compiles and runs on Android (API 26+), where the Java 11
 * {@code Files.readString/writeString} methods are unavailable.
 */
public final class FileIo {

    private FileIo() {
    }

    public static String readString(Path path, Charset charset) throws IOException {
        return new String(Files.readAllBytes(path), charset);
    }

    public static void writeString(Path path, CharSequence content, Charset charset, OpenOption... options) throws IOException {
        byte[] bytes = content.toString().getBytes(charset);
        if (options == null || options.length == 0) {
            Files.write(path, bytes);
        } else {
            Files.write(path, bytes, options);
        }
    }
}
