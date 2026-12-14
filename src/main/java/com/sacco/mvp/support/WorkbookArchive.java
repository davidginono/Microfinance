package com.sacco.mvp.support;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class WorkbookArchive {
    private WorkbookArchive() {}

    public static void checkArchive(byte[] content, int maxEntryBytes) throws IOException {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            int entries = 0;
            int total = 0;
            var buffer = new byte[8192];
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (++entries > 128 || name.contains("vbaproject") || name.contains("externallinks/"))
                    throw new IOException("Unsupported workbook archive");
                int size = 0;
                int read;
                while ((read = zip.read(buffer)) != -1) {
                    size += read;
                    total += read;
                    if (size > maxEntryBytes || total > 16 * 1024 * 1024)
                        throw new IOException("Workbook archive exceeds size limit");
                }
            }
            if (entries == 0) throw new IOException("Empty workbook archive");
        }
    }
}
