package pt.emlinha.network.internal.gtfs;

import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Streams the rows of the tables inside a GTFS ZIP, enforcing a per-table uncompressed size limit. */
final class GtfsArchive implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(GtfsArchive.class);

    /**
     * Decompression guard against zip bombs, not a memory bound: rows are streamed and the heap grows with the rows
     * kept after filtering. Carris Metropolitana's stop_times.txt alone is about 620 MB uncompressed.
     */
    static final long MAX_TABLE_BYTES = 1024L * 1024 * 1024;

    private static final int BOM = 0xFEFF;

    /** A CSV row where missing columns and blank values both read as an empty string. */
    record Row(CSVRecord record) {

        String get(String column) {
            return record.isSet(column) ? record.get(column).trim() : "";
        }

        boolean has(String column) {
            return !get(column).isEmpty();
        }

        /** Some published feeds pad tables with rows of bare commas. */
        boolean isBlank() {
            return record.stream().allMatch(String::isBlank);
        }
    }

    private final ZipFile zip;
    private final long maxTableBytes;

    GtfsArchive(Path file) throws IOException {
        this(file, MAX_TABLE_BYTES);
    }

    GtfsArchive(Path file, long maxTableBytes) throws IOException {
        this.zip = new ZipFile(file.toFile());
        this.maxTableBytes = maxTableBytes;
    }

    void forEachRow(String table, Consumer<Row> action) throws IOException {
        ZipEntry entry = zip.getEntry(table + ".txt");
        if (entry == null) {
            return;
        }
        try (InputStream limited = new SizeLimitedInputStream(zip.getInputStream(entry), entry.getName(), maxTableBytes);
             BufferedReader reader = new BufferedReader(new InputStreamReader(limited, StandardCharsets.UTF_8))) {
            skipBom(reader);
            try (CSVParser csv = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get()
                    .parse(reader)) {
                long[] skipped = {0};
                csv.forEach(record -> {
                    Row row = new Row(record);
                    if (row.isBlank()) {
                        skipped[0]++;
                    } else {
                        action.accept(row);
                    }
                });
                if (skipped[0] > 0) {
                    log.debug("Skipped {} blank rows in {}", skipped[0], entry.getName());
                }
            } catch (UncheckedIOException e) {
                // commons-csv wraps I/O errors raised while iterating records
                throw e.getCause();
            }
        }
    }

    private static void skipBom(BufferedReader reader) throws IOException {
        reader.mark(1);
        if (reader.read() != BOM) {
            reader.reset();
        }
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }

    private static final class SizeLimitedInputStream extends FilterInputStream {

        private final String entryName;
        private final long limit;
        private long count;

        SizeLimitedInputStream(InputStream in, String entryName, long limit) {
            super(in);
            this.entryName = entryName;
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                add(1);
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) {
                add(read);
            }
            return read;
        }

        private void add(int bytes) throws IOException {
            count += bytes;
            if (count > limit) {
                throw new IOException("GTFS table " + entryName + " exceeds " + limit
                        + " uncompressed bytes");
            }
        }
    }
}
