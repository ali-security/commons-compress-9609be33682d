/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.commons.compress.compressors.pack200;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.HashMap;

import org.apache.commons.compress.AbstractTestCase;
import org.apache.commons.compress.archivers.ArchiveEntry;
import org.apache.commons.compress.archivers.ArchiveInputStream;
import org.apache.commons.compress.archivers.ArchiveStreamFactory;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.utils.IOUtils;
import org.apache.commons.io.input.CloseShieldInputStream;
import org.junit.jupiter.api.Test;

public final class Pack200UtilsTest extends AbstractTestCase {

    private long parseEntry(final InputStream is) throws IOException {
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream();
                Pack200CompressorInputStream p = new Pack200CompressorInputStream(is)) {
            return IOUtils.copy(p, bos);
        }
    }

    /**
     * Tests https://issues.apache.org/jira/browse/COMPRESS-675
     *
     * Put 2 pack files inside an archive and then try to unpack them.
     * @throws Exception Test failure.
     */
    @Test
    public void testCompress675() throws Exception {
        // put 2 pack files inside an archive and then try to unpack them.
        final File pack = getFile("bla.pack");
        final File archiveFile = File.createTempFile("COMPRESS-675", ".tar", dir);
        final long expectedCount;
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream();
                Pack200CompressorInputStream inputStream = new Pack200CompressorInputStream(new FileInputStream(pack))) {
            IOUtils.copy(inputStream, bos);
            expectedCount = bos.size() * 2;
        }
        try (OutputStream os = new FileOutputStream(archiveFile);
                TarArchiveOutputStream taos = new TarArchiveOutputStream(os)) {
            final TarArchiveEntry ae = new TarArchiveEntry(pack, "./bla.pack");
            taos.putArchiveEntry(ae);
            try (FileInputStream in = new FileInputStream(pack)) {
                IOUtils.copy(in, taos);
            }
            taos.closeArchiveEntry();
            final TarArchiveEntry ae2 = new TarArchiveEntry(pack, "./bla2.pack");
            taos.putArchiveEntry(ae2);
            try (FileInputStream in = new FileInputStream(pack)) {
                IOUtils.copy(in, taos);
            }
            taos.closeArchiveEntry();
            taos.finish();
            taos.flush();
        }
        // The underlying ChannelInputStream is what causes the problem
        // FileInputStream doesn't show the bug
        //
        // If you use a zip archive instead of a tar archive you
        // get a different number of bytes read, but still not the expected
        try (InputStream is = new FileInputStream(archiveFile);
                TarArchiveInputStream in = new TarArchiveInputStream(is)) {
            ArchiveEntry entry = in.getNextEntry();
            int entries = 0;
            long count = 0;
            while (entry != null) {
                if (in.canReadEntryData(entry)) {
                    @SuppressWarnings("resource")
                    final CloseShieldInputStream wrap = CloseShieldInputStream.wrap(in);
                    count += parseEntry(wrap);
                    entries++;
                }
                entry = in.getNextEntry();
            }
            assertEquals(2, entries);
            assertEquals(expectedCount, count);
        }
    }

    @Test
    public void testNormalize() throws Throwable {
        final File input = getFile("bla.jar");
        final File[] output = createTempDirAndFile();
        try {
            Pack200Utils.normalize(input, output[1], new HashMap<>());
            try (InputStream is = Files.newInputStream(output[1].toPath())) {
                final ArchiveInputStream in = ArchiveStreamFactory.DEFAULT
                        .createArchiveInputStream("jar", is);

                ArchiveEntry entry = in.getNextEntry();
                while (entry != null) {
                    final File archiveEntry = new File(dir, entry.getName());
                    archiveEntry.getParentFile().mkdirs();
                    if (entry.isDirectory()) {
                        archiveEntry.mkdir();
                        entry = in.getNextEntry();
                        continue;
                    }
                    final OutputStream out = Files.newOutputStream(archiveEntry.toPath());
                    IOUtils.copy(in, out);
                    out.close();
                    entry = in.getNextEntry();
                }

                in.close();
            }
        } finally {
            output[1].delete();
            output[0].delete();
        }
    }

    @Test
    public void testNormalizeInPlace() throws Throwable {
        final File input = getFile("bla.jar");
        final File[] output = createTempDirAndFile();
        try {
            InputStream is = Files.newInputStream(input.toPath());
            OutputStream os = null;
            try {
                os = Files.newOutputStream(output[1].toPath());
                IOUtils.copy(is, os);
            } finally {
                is.close();
                if (os != null) {
                    os.close();
                }
            }

            Pack200Utils.normalize(output[1]);
            is = Files.newInputStream(output[1].toPath());
            try {
                final ArchiveInputStream in = ArchiveStreamFactory.DEFAULT
                    .createArchiveInputStream("jar", is);

                ArchiveEntry entry = in.getNextEntry();
                while (entry != null) {
                    final File archiveEntry = new File(dir, entry.getName());
                    archiveEntry.getParentFile().mkdirs();
                    if (entry.isDirectory()) {
                        archiveEntry.mkdir();
                        entry = in.getNextEntry();
                        continue;
                    }
                    final OutputStream out = Files.newOutputStream(archiveEntry.toPath());
                    IOUtils.copy(in, out);
                    out.close();
                    entry = in.getNextEntry();
                }

                in.close();
            } finally {
                is.close();
            }
        } finally {
            output[1].delete();
            output[0].delete();
        }
    }

}
