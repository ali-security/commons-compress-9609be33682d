/*
 *  Licensed to the Apache Software Foundation (ASF) under one or more
 *  contributor license agreements.  See the NOTICE file distributed with
 *  this work for additional information regarding copyright ownership.
 *  The ASF licenses this file to You under the Apache License, Version 2.0
 *  (the "License"); you may not use this file except in compliance with
 *  the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
package org.apache.commons.compress.harmony.unpack200;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarOutputStream;

import org.apache.commons.compress.harmony.pack200.Pack200Adapter;
import org.apache.commons.compress.harmony.pack200.Pack200Exception;
import org.apache.commons.compress.java.util.jar.Pack200.Unpacker;
import org.apache.commons.compress.utils.BoundedInputStream;
import org.apache.commons.compress.utils.IOUtils;

/**
 * This class provides the binding between the standard Pack200 interface and the internal interface for (un)packing. As
 * this uses generics for the SortedMap, this class must be compiled and run on a Java 1.5 system. However, Java 1.5 is
 * not necessary to use the internal libraries for unpacking.
 */
public class Pack200UnpackerAdapter extends Pack200Adapter implements Unpacker {

    /**
     * A {@link BoundedInputStream} that supports {@link #mark(int)} and {@link #reset()} when the wrapped stream does,
     * restoring the number of remaining bytes on reset, and that closes the wrapped stream.
     */
    private static final class MarkableBoundedInputStream extends BoundedInputStream {

        private final InputStream in;

        private long bytesRemaining;

        private long markedBytesRemaining;

        MarkableBoundedInputStream(final InputStream in, final long size) {
            super(in, size);
            this.in = in;
            this.bytesRemaining = size;
            this.markedBytesRemaining = size;
        }

        @Override
        public int available() throws IOException {
            return (int) Math.min(in.available(), bytesRemaining);
        }

        @Override
        public void close() {
            IOUtils.closeQuietly(in);
        }

        @Override
        public long getBytesRemaining() {
            return bytesRemaining;
        }

        @Override
        public void mark(final int readLimit) {
            in.mark(readLimit);
            markedBytesRemaining = bytesRemaining;
        }

        @Override
        public boolean markSupported() {
            return in.markSupported();
        }

        @Override
        public int read() throws IOException {
            if (bytesRemaining <= 0) {
                return -1;
            }
            final int b = in.read();
            if (b >= 0) {
                bytesRemaining--;
            }
            return b;
        }

        @Override
        public int read(final byte[] b, final int off, final int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (bytesRemaining <= 0) {
                return -1;
            }
            final int bytesRead = in.read(b, off, (int) Math.min(len, bytesRemaining));
            if (bytesRead > 0) {
                bytesRemaining -= bytesRead;
            }
            return bytesRead;
        }

        @Override
        public void reset() throws IOException {
            in.reset();
            bytesRemaining = markedBytesRemaining;
        }

        @Override
        public long skip(final long n) throws IOException {
            final long bytesSkipped = in.skip(Math.min(n, bytesRemaining));
            if (bytesSkipped > 0) {
                bytesRemaining -= bytesSkipped;
            }
            return bytesSkipped;
        }
    }

    /**
     * Gets the number of bytes that can still be read from the given stream, if that number can be determined.
     *
     * @param inputStream The stream.
     * @return the number of bytes remaining, or -1 if unknown.
     */
    private static long getBytesRemaining(final InputStream inputStream) {
        if (inputStream instanceof BoundedInputStream) {
            return ((BoundedInputStream) inputStream).getBytesRemaining();
        }
        if (inputStream instanceof FileInputStream) {
            try {
                final FileChannel channel = ((FileInputStream) inputStream).getChannel();
                final long size = channel.size();
                final long position = channel.position();
                if (size > 0 && position <= size) {
                    return size - position;
                }
            } catch (final IOException e) {
                // Not a regular file, the size is unknown.
            }
        }
        return -1;
    }

    /**
     * Creates a new BoundedInputStream bound by the size of the given file.
     * <p>
     * The new BoundedInputStream wraps a new {@link BufferedInputStream}.
     * </p>
     *
     * @param file The file.
     * @param bufferSize The buffer size.
     * @return a new BoundedInputStream
     * @throws IOException if an I/O error occurs
     */
    @SuppressWarnings("resource") // Caller closes.
    static BoundedInputStream newBoundedInputStream(final File file, final int bufferSize) throws IOException {
        final Path path = file.toPath();
        return new MarkableBoundedInputStream(new BufferedInputStream(Files.newInputStream(path), bufferSize),
            Files.size(path));
    }

    /**
     * Wraps the given stream in a stream that supports mark and reset, bound by the number of bytes the given stream can
     * still provide when that number can be determined, i.e. the given stream is a {@link BoundedInputStream} or a
     * {@link FileInputStream} on a regular file.
     * <p>
     * The bound lets decoders reject counts that exceed the available input before allocating memory for them.
     * </p>
     *
     * @param inputStream The stream to wrap.
     * @return a stream that supports mark and reset, bound when possible.
     */
    @SuppressWarnings("resource") // Caller closes.
    static InputStream newBoundedInputStream(final InputStream inputStream) {
        if (inputStream == null || inputStream instanceof MarkableBoundedInputStream) {
            // Nothing to bound, or already bound.
            return inputStream;
        }
        final long bytesRemaining = getBytesRemaining(inputStream);
        final InputStream markable = inputStream.markSupported() ? inputStream : new BufferedInputStream(inputStream);
        // No limit if unknown
        return bytesRemaining < 0 ? markable : new MarkableBoundedInputStream(markable, bytesRemaining);
    }

    /*
     * (non-Javadoc)
     *
     * @see org.apache.commons.compress.java.util.jar.Pack200.Unpacker#unpack(java.io.InputStream,
     * java.util.jar.JarOutputStream)
     */
    @Override
    public void unpack(final InputStream in, final JarOutputStream out) throws IOException {
        if (in == null || out == null) {
            throw new IllegalArgumentException("Must specify both input and output streams");
        }
        completed(0);
        try {
            new Archive(in, out).unpack();
        } catch (final Pack200Exception e) {
            throw new IOException("Failed to unpack Jar:" + e);
        }
        completed(1);
    }

    /*
     * (non-Javadoc)
     *
     * @see org.apache.commons.compress.java.util.jar.Pack200.Unpacker#unpack(java.io.File,
     * java.util.jar.JarOutputStream)
     */
    @Override
    public void unpack(final File file, final JarOutputStream out) throws IOException {
        if (file == null || out == null) {
            throw new IllegalArgumentException("Must specify both input and output streams");
        }
        final int size = (int) file.length();
        final int bufferSize = size > 0 && size < DEFAULT_BUFFER_SIZE ? size : DEFAULT_BUFFER_SIZE;
        try (final InputStream in = newBoundedInputStream(file, bufferSize)) {
            unpack(in, out);
        }
    }
}
