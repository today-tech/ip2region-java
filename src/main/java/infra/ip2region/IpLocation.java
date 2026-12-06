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

import org.jspecify.annotations.Nullable;

/**
 * IP 地址对应的地理位置。对不提供区域字段的数据库，{@code area} 为 {@link #UNKNOWN}。
 *
 * @param country 国家或地区
 * @param province 省份或一级行政区
 * @param city 城市
 * @param area 区域
 * @param isp 网络运营商
 * @author <a href="https://github.com/TAKETODAY">Harry Yang</a>
 * @since 1.0 2023/2/14 17:57
 */
public record IpLocation(String country, String province, String city, String area, String isp) {

  /**
   * 本地网络
   */
  public static final String LAN = "LAN";

  /**
   * 未知地址
   */
  public static final String UNKNOWN = "UNKNOWN";

  /**
   * 将 {@code null} 和 {@code "0"} 转为 {@link #UNKNOWN}，将内网标记转为 {@link #LAN}。
   *
   * @param country 国家或地区
   * @param province 省份或一级行政区
   * @param city 城市
   * @param area 区域
   * @param isp 网络运营商
   */
  public IpLocation(@Nullable String country, @Nullable String province,
          @Nullable String city, @Nullable String area, @Nullable String isp) {
    this.country = defaultValue(country);
    this.province = defaultValue(province);
    this.city = defaultValue(city);
    this.area = defaultValue(area);
    this.isp = defaultValue(isp);
  }

  private static String defaultValue(@Nullable String value) {
    if (value == null || "0".equals(value)) {
      return UNKNOWN;
    }
    else if ("内网IP".equals(value)) {
      return LAN;
    }
    return value;
  }

}
