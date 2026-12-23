package com.eslam.flash.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/** A readable byte source the sender can open at an offset (a File, or an Android content Uri). */
public interface Source {
    String name();

    long size();

    /** Stream positioned at {@code offset}; the caller reads exactly the requested length. */
    InputStream open(long offset) throws IOException;

    final class FileSource implements Source {
        private final String name;
        private final File file;

        public FileSource(String name, File file) {
            this.name = name;
            this.file = file;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public long size() {
            return file.length();
        }

        @Override
        public InputStream open(long offset) throws IOException {
            FileInputStream in = new FileInputStream(file);
            long skipped = 0;
            while (skipped < offset) {
                long s = in.skip(offset - skipped);
                if (s <= 0) {
                    if (in.read() < 0) throw new IOException("unexpected end of " + file);
                    s = 1;
                }
                skipped += s;
            }
            return in;
        }
    }
}
