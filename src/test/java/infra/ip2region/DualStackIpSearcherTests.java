/*
 * Original Author -> Harry Yang (taketoday@foxmail.com) https://taketoday.cn
 * Copyright © Harry Yang & 2023 - 2025 All Rights Reserved.
 *
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS HEADER
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see [http://www.gnu.org/licenses/]
 */

package infra.ip2region;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import infra.core.io.ByteArrayResource;
import infra.core.io.ClassPathResource;
import infra.core.io.FileSystemResource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class DualStackIpSearcherTests {

  private static final ClassPathResource IPV4 = new ClassPathResource("fixtures/ip2region_v4.xdb");

  private static final ClassPathResource IPV6 = new ClassPathResource("fixtures/ip2region_v6.xdb");

  private static final String IPV4_ADDRESS = "1.0.1.1";

  private static final String IPV6_ADDRESS = "2001:4860:4860::8888";

  private static final String IPV4_REGION = "中国|福建省|福州市|中国电信|CN";

  private static final String IPV6_REGION = "United States|Florida|Miami|Google LLC|US";

  @Test
  void detectsDatabaseVersionAndMapsRegions() {
    try (IpSearcher v4 = IpSearcher.forResource(IPV4); IpSearcher v6 = IpSearcher.forResource(IPV6)) {
      assertThat(v4.search(IPV4_ADDRESS)).isEqualTo(IPV4_REGION);
      assertThat(v4.find(IPV4_ADDRESS))
              .isEqualTo(new IpLocation("中国", "福建省", "福州市", IpLocation.UNKNOWN, "中国电信"));
      assertThat(v6.search(IPV6_ADDRESS)).isEqualTo(IPV6_REGION);
      assertThat(v6.find(IPV6_ADDRESS))
              .isEqualTo(new IpLocation("United States", "Florida", "Miami", IpLocation.UNKNOWN, "Google LLC"));
      assertThat(v6.search("2001:4860:4860:0000:0000:0000:0000:8888")).isEqualTo(IPV6_REGION);
      assertThat(v6.search("2001:4860:4860::0.0.136.136")).isEqualTo(IPV6_REGION);
      assertThat(v6.search("240E:3B7:3273:51D0:FFFF:FFFF:FFFF:FFFF")).isEqualTo("中国|广东省|深圳市|电信|CN");
      assertThat(v6.find("240e:3b7:3273:51d1::")).isNull();
      assertThat(v6.search("::ffff:192.0.2.1")).isNull();
      assertThat(v6.search("::")).isNull();
      assertThatIllegalArgumentException().isThrownBy(() -> v4.search(IPV6_ADDRESS)).withMessageContaining("IPv6");
      assertThatIllegalArgumentException().isThrownBy(() -> v6.search(IPV4_ADDRESS)).withMessageContaining("IPv4");
      assertThatIllegalArgumentException().isThrownBy(() -> v6.search(0L)).withMessageContaining("IPv4");
    }
  }

  @Test
  void acceptsEarlierFourFieldXdb3Data() throws IOException {
    byte[] bytes = IPV6.getContentAsByteArray();
    ByteBuffer xdb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    // The 2001::/16 vector contains two other records before 2001:4860:4860::8888.
    int segment = xdb.getInt(256 + 0x2001 * 8) + 2 * 38;
    int length = Short.toUnsignedInt(xdb.getShort(segment + 32));
    int offset = xdb.getInt(segment + 34);
    assertThat(new String(bytes, offset, length, StandardCharsets.UTF_8)).isEqualTo(IPV6_REGION);
    xdb.putShort(segment + 32, (short) (length - "|US".length()));
    try (IpSearcher searcher = IpSearcher.forBuffer(bytes)) {
      assertThat(searcher.search(IPV6_ADDRESS)).isEqualTo("United States|Florida|Miami|Google LLC");
      assertThat(searcher.find(IPV6_ADDRESS))
              .isEqualTo(new IpLocation("United States", "Florida", "Miami", IpLocation.UNKNOWN, "Google LLC"));
    }
  }

  @Test
  void combinesLegacyIpv4WithIpv6() {
    byte[] region = "0|0|0|内网IP|内网IP".getBytes(StandardCharsets.UTF_8);
    int headerSize = 256;
    int dataOffset = headerSize + 256 * 256 * 8;
    int segmentOffset = dataOffset + region.length;
    ByteBuffer xdb = ByteBuffer.allocate(segmentOffset + 14).order(ByteOrder.LITTLE_ENDIAN);
    xdb.putShort(0, (short) 2);
    xdb.putShort(2, (short) 1);
    xdb.putInt(8, segmentOffset);
    xdb.putInt(12, segmentOffset);
    int loopbackVector = headerSize + 0x7f00 * 8;
    xdb.putInt(loopbackVector, segmentOffset);
    xdb.putInt(loopbackVector + 4, segmentOffset);
    xdb.position(dataOffset);
    xdb.put(region);
    xdb.putInt(0x7f000001);
    xdb.putInt(0x7f000001);
    xdb.putShort((short) region.length);
    xdb.putInt(dataOffset);
    try (IpSearcher searcher = IpSearcher.builder()
            .ipv4(new ByteArrayResource(xdb.array()))
            .ipv6(IPV6)
            .build()) {
      assertThat(searcher.find("127.0.0.1"))
              .isEqualTo(new IpLocation("0", "0", "内网IP", "0", "内网IP"));
      assertThat(searcher.search(IPV6_ADDRESS)).isEqualTo(IPV6_REGION);
    }
  }

  @ParameterizedTest
  @EnumSource(IpSearcher.CachePolicy.class)
  void searchesFilesAndCloses(IpSearcher.CachePolicy cachePolicy, @TempDir Path directory) throws IOException {
    Path file = directory.resolve("db.xdb");
    Files.copy(IPV6.getFilePath(), file);
    IpSearcher searcher = IpSearcher.forFile(file.toFile(), cachePolicy);
    try (searcher) {
      assertThat(searcher.search(IPV6_ADDRESS)).isEqualTo(IPV6_REGION);
    }
    searcher.close();
    assertThatIllegalStateException().isThrownBy(() -> searcher.find(IPV6_ADDRESS))
            .isExactlyInstanceOf(IllegalStateException.class).withMessageContaining("closed");
    Files.delete(file);
  }

  @Test
  void validatesDatabaseHeadersAndAvailability(@TempDir Path directory) throws IOException {
    assertThatIllegalArgumentException().isThrownBy(() -> IpSearcher.builder().ipv4(IPV6).build())
            .withMessageContaining("Expected IPv4 database, found IPv6");
    assertThatIllegalArgumentException().isThrownBy(() -> IpSearcher.builder()
                    .ipv4(IPV4, IpSearcher.CachePolicy.FILE).ipv6(IPV4, IpSearcher.CachePolicy.VECTOR_INDEX).build())
            .withMessageContaining("Expected IPv6 database, found IPv4");
    assertThatIllegalStateException().isThrownBy(() -> IpSearcher.builder().build())
            .withMessageContaining("At least one");
    assertThatExceptionOfType(IpDatabaseException.class)
            .isThrownBy(() -> IpSearcher.forResource(new ClassPathResource("missing.xdb")))
            .withMessageContaining("missing.xdb").withCauseInstanceOf(IOException.class);
    assertThatExceptionOfType(IpDatabaseException.class)
            .isThrownBy(() -> IpSearcher.forFile(directory.resolve("missing.xdb").toString(), IpSearcher.CachePolicy.FILE))
            .withMessageContaining("missing.xdb").withCauseInstanceOf(IOException.class);
    assertThatIllegalArgumentException().isThrownBy(() -> IpSearcher.forBuffer(new byte[8]))
            .withMessageContaining("size");
    byte[] unknownStructure = IPV6.getContentAsByteArray();
    unknownStructure[0] = 99;
    assertThatIllegalArgumentException().isThrownBy(() -> IpSearcher.forBuffer(unknownStructure))
            .withMessageContaining("structure version: 99");
    byte[] unsupportedPointerWidth = IPV6.getContentAsByteArray();
    unsupportedPointerWidth[18] = 8;
    assertThatIllegalArgumentException().isThrownBy(() -> IpSearcher.forBuffer(unsupportedPointerWidth))
            .withMessageContaining("pointer width");
  }

  @Test
  void reportsDatabaseReadFailure(@TempDir Path directory) throws IOException {
    Path file = directory.resolve("db.xdb");
    Files.copy(IPV6.getFilePath(), file);
    try (IpSearcher searcher = IpSearcher.forFile(file.toFile(), IpSearcher.CachePolicy.FILE)) {
      try (var channel = Files.newByteChannel(file, StandardOpenOption.WRITE)) {
        channel.truncate(0);
      }
      assertThatExceptionOfType(IpDatabaseException.class)
              .isThrownBy(() -> searcher.search(IPV6_ADDRESS))
              .withCauseInstanceOf(IOException.class);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = { "", "localhost", "1.2.3", "1.2.3.4.", "-1.2.3.4", "+1.2.3.4", "1.2.3.256",
          " 1.2.3.4", "2001:db8", "2001::db8::1", "2001:db8:::1", "2001:db8::g", "::ffff:192.0.2.256",
          "1:2:3:4:5:6:7:8::", "1:2:3:4:5:6:7:8:9", "192.0.2.1::", "[::1]", "fe80::1%en0" })
  void rejectsInvalidLiterals(String address) {
    try (IpSearcher searcher = IpSearcher.builder().ipv4(IPV4).ipv6(IPV6).build()) {
      assertThatIllegalArgumentException().isThrownBy(() -> searcher.search(address)).withMessageContaining("Invalid IP address");
    }
  }

  @ParameterizedTest
  @CsvSource({ "MEMORY, MEMORY", "MEMORY, FILE", "VECTOR_INDEX, MEMORY", "VECTOR_INDEX, FILE" })
  @Timeout(10)
  void sharesOneSearcherAcrossConcurrentIpv4AndIpv6Queries(IpSearcher.CachePolicy ipv4Policy,
          IpSearcher.CachePolicy ipv6Policy) throws Exception {
    try (IpSearcher searcher = IpSearcher.builder()
            .ipv4(new FileSystemResource(IPV4.getFile()), ipv4Policy)
            .ipv6(IPV6, ipv6Policy)
            .build()) {
      var executor = Executors.newFixedThreadPool(8);
      try {
        List<Callable<Void>> queries = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
          queries.add(() -> {
            for (int j = 0; j < 30; j++) {
              assertThat(searcher.search(IPV4_ADDRESS)).isEqualTo(IPV4_REGION);
              assertThat(searcher.search(IPV6_ADDRESS)).isEqualTo(IPV6_REGION);
              assertThat(searcher.search("2001:200:101::")).isEqualTo("Japan|Tokyo|Tokyo|WIDE Project|JP");
              assertThat(searcher.search("1.0.2.0")).isNull();
            }
            return null;
          });
        }
        for (var result : executor.invokeAll(queries)) {
          result.get();
        }
      }
      finally {
        executor.shutdownNow();
      }
    }
  }

}
