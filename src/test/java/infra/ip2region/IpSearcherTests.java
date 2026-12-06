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

import java.io.IOException;
import java.util.Arrays;

import infra.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author <a href="https://github.com/TAKETODAY">Harry Yang</a>
 * @since 2.0 2023/2/14 17:26
 */
class IpSearcherTests {

  private static final ClassPathResource IPV4 = new ClassPathResource("ip2region_v4.xdb");

  @Test
  void forBuffer() throws IOException {
    byte[] contents = IPV4.getContentAsByteArray();
    try (IpSearcher ipSearcher = IpSearcher.forBuffer(contents)) {
      Arrays.fill(contents, (byte) 0);
      assertThat(ipSearcher.search("1.0.1.1")).isEqualTo("中国|福建省|福州市|中国电信|CN");
    }
  }

  @Test
  void local() {
    try (IpSearcher ipSearcher = IpSearcher.forResource(IPV4)) {
      assertThat(ipSearcher.find("127.0.0.1"))
              .isEqualTo(new IpLocation("Reserved", "Reserved", "Reserved", IpLocation.UNKNOWN, IpLocation.UNKNOWN));
    }
  }

  @Test
  void find() {
    try (IpSearcher ipSearcher = IpSearcher.forResource(IPV4)) {
      assertThat(ipSearcher.find("1.0.1.1"))
              .isEqualTo(new IpLocation("中国", "福建省", "福州市", IpLocation.UNKNOWN, "中国电信"));
    }
  }

  @Test
  void defaultValue() {
    IpLocation location = new IpLocation(null, "0", "内网IP", "浦东新区", null);
    assertThat(location.country()).isEqualTo(IpLocation.UNKNOWN);
    assertThat(location.province()).isEqualTo(IpLocation.UNKNOWN);
    assertThat(location.city()).isEqualTo(IpLocation.LAN);
    assertThat(location.area()).isEqualTo("浦东新区");
    assertThat(location.isp()).isEqualTo(IpLocation.UNKNOWN);
  }

  @Test
  void forResource() {
    try (IpSearcher ipSearcher = IpSearcher.forResource(IPV4)) {
      assertThat(ipSearcher.search("1.0.1.1"))
              .isEqualTo("中国|福建省|福州市|中国电信|CN");
    }
  }

  @Test
  void forDefaultResourceLocation() {
    try (IpSearcher ipSearcher = IpSearcher.forDefaultResourceLocation()) {
      assertThat(ipSearcher.search("1.0.1.1"))
              .isEqualTo("中国|福建省|福州市|中国电信|CN");
      assertThat(ipSearcher.find("240e:3b7:3272:d8d0::1"))
              .isEqualTo(new IpLocation("中国", "广东省", "深圳市", IpLocation.UNKNOWN, "电信"));
    }
  }

  @Test
  void unsignedIpv4NumberAtEndOfDatabase() {
    try (IpSearcher ipSearcher = IpSearcher.forResource(IPV4)) {
      assertThat(ipSearcher.search(Integer.toUnsignedLong(-1))).isEqualTo("Reserved|Reserved|Reserved|0|0");
    }
  }

}
