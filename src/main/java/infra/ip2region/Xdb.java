/*
 * Xdb lookup adapted from the ip2region Java binding (3.3.8).
 * Copyright 2022, 2025 The Ip2Region Authors. All rights reserved.
 * See META-INF/LICENSE-ip2region.txt for the upstream license.
 */

package infra.ip2region;

import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import infra.core.io.ClassPathResource;

/**
 * 单个 xdb 数据库。文件查询和关闭使用同一个实例锁，内存查询只读取不可变数据。
 */
final class Xdb implements AutoCloseable {

  private static final int HEADER_SIZE = 256;

  private static final int VECTOR_ENTRY_SIZE = 8;

  private static final int VECTOR_SIZE = 256 * 256 * VECTOR_ENTRY_SIZE;

  private static final int DATA_START = HEADER_SIZE + VECTOR_SIZE;

  public final Version version;

  private final @Nullable RandomAccessFile file;

  private final @Nullable Path temporaryFile;

  private final byte @Nullable [] content;

  private final byte @Nullable [] vector;

  private final boolean legacy;

  private final long firstSegment;

  private final long lastSegment;

  private Xdb(byte[] header, long size, @Nullable Version expected, byte @Nullable [] content,
          @Nullable RandomAccessFile file, byte @Nullable [] vector, @Nullable Path temporaryFile) {
    if (size <= DATA_START || size > 0xFFFF_FFFFL) {
      throw new IllegalArgumentException("Unsupported xdb size: " + size);
    }
    int structure = uint16(header, 0);
    legacy = structure == 2;
    version = switch (structure) {
      case 2 -> Version.IPv4;
      case 3 -> switch (uint16(header, 16)) {
        case 4 -> Version.IPv4;
        case 6 -> Version.IPv6;
        default -> throw new IllegalArgumentException("Unsupported xdb IP version: " + uint16(header, 16));
      };
      default -> throw new IllegalArgumentException("Unsupported xdb structure version: " + structure);
    };
    if (uint16(header, 2) != 1 || (!legacy && uint16(header, 18) != 4)) {
      throw new IllegalArgumentException("Unsupported xdb index format or pointer width");
    }
    if (expected != null && version != expected) {
      throw new IllegalArgumentException("Expected " + expected + " database, found " + version);
    }
    firstSegment = uint32(header, 8);
    lastSegment = uint32(header, 12);
    if (firstSegment < DATA_START || lastSegment < firstSegment || lastSegment + version.segmentSize > size
            || (lastSegment - firstSegment) % version.segmentSize != 0) {
      throw new IllegalArgumentException("Invalid xdb segment index bounds");
    }
    this.content = content;
    this.file = file;
    this.vector = vector;
    this.temporaryFile = temporaryFile;
  }

  static Xdb inMemory(byte[] content, @Nullable Version expected) {
    return new Xdb(content, content.length, expected, content, null, null, null);
  }

  static Xdb openFile(File path, @Nullable Version expected, boolean cacheVector) throws IOException {
    return openFile(path, expected, cacheVector, null);
  }

  static Xdb openTemporaryFile(ClassPathResource resource, @Nullable Version expected, boolean cacheVector)
          throws IOException {
    Path temporaryFile = Files.createTempFile("ip2region-", ".xdb");
    try {
      try (InputStream input = resource.getInputStream();
              OutputStream output = Files.newOutputStream(temporaryFile)) {
        input.transferTo(output);
      }
      return openFile(temporaryFile.toFile(), expected, cacheVector, temporaryFile);
    }
    catch (IOException | RuntimeException | Error e) {
      deleteAfterFailure(temporaryFile, e);
      throw e;
    }
  }

  private static Xdb openFile(File path, @Nullable Version expected, boolean cacheVector,
          @Nullable Path temporaryFile) throws IOException {
    RandomAccessFile file = new RandomAccessFile(path, "r");
    try {
      if (file.length() <= DATA_START) {
        throw new IllegalArgumentException("Truncated xdb file");
      }
      byte[] header = new byte[HEADER_SIZE];
      file.readFully(header);
      byte[] vector = cacheVector ? new byte[VECTOR_SIZE] : null;
      if (vector != null) {
        file.readFully(vector);
      }
      return new Xdb(header, file.length(), expected, null, file, vector, temporaryFile);
    }
    catch (IOException | RuntimeException | Error e) {
      closeAfterFailure(file, e);
      throw e;
    }
  }

  @Nullable IpLocation find(byte[] ip) throws IOException {
    String region = search(ip);
    if (region == null) {
      return null;
    }
    String[] fields = region.split("\\|", -1);
    if (fields.length < (legacy ? 5 : 4)) {
      throw new IOException("Invalid xdb region: too few fields for IpLocation");
    }
    return legacy
            ? new IpLocation(fields[0], fields[2], fields[3], fields[1], fields[4])
            : new IpLocation(fields[0], fields[1], fields[2], IpLocation.UNKNOWN, fields[3]);
  }

  @Nullable String search(byte[] ip) throws IOException {
    int vectorOffset = ((Byte.toUnsignedInt(ip[0]) << 8) | Byte.toUnsignedInt(ip[1])) * VECTOR_ENTRY_SIZE;
    byte[] pointers;
    int pointerOffset;
    if (content != null) {
      pointers = content;
      pointerOffset = HEADER_SIZE + vectorOffset;
    }
    else if (vector != null) {
      pointers = vector;
      pointerOffset = vectorOffset;
    }
    else {
      pointers = new byte[VECTOR_ENTRY_SIZE];
      read(HEADER_SIZE + vectorOffset, pointers);
      pointerOffset = 0;
    }
    long start = uint32(pointers, pointerOffset);
    long end = uint32(pointers, pointerOffset + 4);
    if (start == 0 && end == 0) {
      return null;
    }

    int segmentSize = version.segmentSize;
    // The maker may store a one-past-the-end pointer for the final vector entry.
    if (end == lastSegment + segmentSize) {
      end = lastSegment;
    }
    if (start < firstSegment || end > lastSegment || start > end
            || (start - firstSegment) % segmentSize != 0 || (end - firstSegment) % segmentSize != 0) {
      throw new IOException("Invalid xdb vector index bounds");
    }

    byte[] segment = new byte[segmentSize];
    long low = 0;
    long high = (end - start) / segmentSize;
    while (low <= high) {
      long middle = (low + high) >>> 1;
      read(start + middle * segmentSize, segment);
      if (version.compare(ip, segment, 0) < 0) {
        high = middle - 1;
      }
      else if (version.compare(ip, segment, ip.length) > 0) {
        low = middle + 1;
      }
      else {
        int length = uint16(segment, 2 * ip.length);
        if (length == 0) {
          return null;
        }
        long offset = uint32(segment, 2 * ip.length + 2);
        if (offset < DATA_START || offset + length > firstSegment) {
          throw new IOException("Invalid xdb region bounds");
        }
        byte[] region = new byte[length];
        read(offset, region);
        return new String(region, StandardCharsets.UTF_8);
      }
    }
    return null;
  }

  private void read(long offset, byte[] bytes) throws IOException {
    if (content != null) {
      System.arraycopy(content, (int) offset, bytes, 0, bytes.length);
    }
    else {
      assert file != null;
      file.seek(offset);
      file.readFully(bytes);
    }
  }

  boolean isFileBacked() {
    return file != null;
  }

  @Override
  public synchronized void close() throws IOException {
    try {
      if (file != null) {
        file.close();
      }
    }
    catch (IOException | RuntimeException | Error e) {
      if (temporaryFile != null) {
        deleteAfterFailure(temporaryFile, e);
      }
      throw e;
    }
    if (temporaryFile != null) {
      Files.deleteIfExists(temporaryFile);
    }
  }

  void closeAfterFailure(Throwable cause) {
    try {
      close();
    }
    catch (IOException | RuntimeException e) {
      cause.addSuppressed(e);
    }
  }

  private static void closeAfterFailure(RandomAccessFile file, Throwable cause) {
    try {
      file.close();
    }
    catch (IOException e) {
      cause.addSuppressed(e);
    }
  }

  private static void deleteAfterFailure(Path path, Throwable cause) {
    try {
      Files.deleteIfExists(path);
    }
    catch (IOException | RuntimeException e) {
      cause.addSuppressed(e);
    }
  }

  private static int uint16(byte[] bytes, int offset) {
    return Byte.toUnsignedInt(bytes[offset]) | (Byte.toUnsignedInt(bytes[offset + 1]) << 8);
  }

  private static long uint32(byte[] bytes, int offset) {
    return uint16(bytes, offset) | ((long) uint16(bytes, offset + 2) << 16);
  }

  enum Version {
    IPv4(14),
    IPv6(38);

    private final int segmentSize;

    Version(int segmentSize) {
      this.segmentSize = segmentSize;
    }

    int compare(byte[] ip, byte[] segment, int offset) {
      if (this == IPv6) {
        return Arrays.compareUnsigned(ip, 0, ip.length, segment, offset, offset + ip.length);
      }
      // IPv4 segment bounds are stored in little-endian order for xdb 2.0 compatibility.
      for (int i = 0; i < ip.length; i++) {
        int result = Byte.compareUnsigned(ip[i], segment[offset + ip.length - 1 - i]);
        if (result != 0) {
          return result;
        }
      }
      return 0;
    }
  }

}
