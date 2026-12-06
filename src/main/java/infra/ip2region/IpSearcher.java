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

import java.io.File;
import java.io.IOException;

import infra.core.io.ClassPathResource;
import infra.core.io.FileSystemResource;
import infra.core.io.Resource;
import infra.util.Assert;

/**
 * 线程安全的离线 IP 地址查询器。可配置 IPv4、IPv6 或双协议，查询时自动分流。
 * 内存查询不加锁，文件查询仅在同一数据库内串行执行。
 * 工厂方法从 xdb 文件头识别地址版本；通过 {@link Builder} 配置时，数据库版本必须
 * 与配置项匹配。支持 xdb 2.0 (IPv4) 和 xdb 3.0 (IPv4/IPv6)。
 * <p>
 * 核心算法代码来自 <a href="https://github.com/lionsoul2014/ip2region">ip2region</a>
 * <p>
 * 建议将查询器保存为字段，在多次查询之间复用。使用文件直读或向量索引缓存时，
 * 由持有查询器的组件在生命周期结束时调用 {@link #close()}。
 * <p>
 * 使用内置内存数据库的示例：
 * <pre> {@code
 *  public final class IpLookup {
 *    private static final IpSearcher SEARCHER = IpSearcher.forDefaultResourceLocation();
 *
 *    public static @Nullable IpLocation find(String ip) {
 *      return SEARCHER.find(ip);
 *    }
 *  }
 * }
 * </pre>
 *
 * @author <a href="https://github.com/TAKETODAY">Harry Yang</a>
 * @since 1.0 2023/2/14 17:26
 */
public abstract sealed class IpSearcher implements AutoCloseable
        permits IpSearcher.MemoryIpSearcher, IpSearcher.FileIpSearcher {

  static final String IPV4_LOCATION = "ip2region_v4.xdb";

  static final String IPV6_LOCATION = "ip2region_v6.xdb";

  private volatile @Nullable Databases databases;

  private IpSearcher(@Nullable Xdb ipv4, @Nullable Xdb ipv6) {
    this.databases = new Databases(ipv4, ipv6);
  }

  /**
   * 查询结构化地理数据。旧版 xdb 的字段顺序为国家、区域、省份、城市、运营商；
   * 新版上游数据为国家、省份、城市、运营商及可选国家代码，区域字段为 UNKNOWN。
   *
   * @param ip IPv4 或 IPv6 字面量
   * @return 地理数据，无匹配记录时返回 {@code null}
   * @throws IllegalArgumentException 地址非法或未配置对应版本的数据库
   * @throws IllegalStateException 查询器已关闭、数据库无法读取或记录的字段不足
   * @see #search(String)
   */
  public @Nullable IpLocation find(String ip) {
    return lookup(IpAddress.parse(ip), Xdb::find);
  }

  /**
   * 查询原始的 {@code |} 分隔区域信息，保留 xdb 中的字段顺序。
   *
   * @param ip IPv4 或 IPv6 字面量（不解析主机名）
   * @return 原始区域信息，无匹配记录时返回 {@code null}
   * @throws IllegalArgumentException 地址非法或未配置对应版本的数据库
   * @throws IllegalStateException 查询器已关闭或数据库无法读取
   */
  public @Nullable String search(String ip) {
    return lookup(IpAddress.parse(ip), Xdb::search);
  }

  /**
   * 按无符号 32 位数值查询 IPv4 地址。
   *
   * @param ip IPv4 数值，范围为 0 至 4294967295（含）
   * @return 原始区域信息，无匹配记录时返回 {@code null}
   * @throws IllegalArgumentException 数值越界或未配置 IPv4 数据库
   * @throws IllegalStateException 查询器已关闭或数据库无法读取
   * @see #search(String)
   */
  public @Nullable String search(long ip) {
    if (ip < 0 || ip > 0xffffffffL) {
      throw new IllegalArgumentException("Invalid IPv4 address: " + ip);
    }
    byte[] address = {
            (byte) (ip >>> 24),
            (byte) (ip >>> 16),
            (byte) (ip >>> 8),
            (byte) ip
    };
    return lookup(address, Xdb::search);
  }

  private <T> @Nullable T lookup(byte[] address, Lookup<T> lookup) {
    Databases current = requireOpen();
    Xdb xdb = address.length == 4 ? current.ipv4() : current.ipv6();
    if (xdb == null) {
      String version = address.length == 4 ? "IPv4" : "IPv6";
      throw new IllegalArgumentException("No " + version + " database configured");
    }
    try {
      return executeLookup(xdb, address, lookup);
    }
    catch (IOException e) {
      throw new IllegalStateException("Cannot read ip2region database", e);
    }
  }

  abstract <T> @Nullable T executeLookup(Xdb xdb, byte[] address, Lookup<T> lookup) throws IOException;

  final Databases requireOpen() {
    Databases current = databases;
    if (current == null) {
      throw new IllegalStateException("IpSearcher is closed");
    }
    return current;
  }

  /**
   * 停止接受新查询，等待正在读取文件的查询结束并释放文件资源。可重复调用。
   * 已获取数据的内存查询仍可完成。
   *
   * @throws IllegalStateException 无法释放数据库资源
   */
  @Override
  public synchronized void close() {
    Databases current = databases;
    if (current == null) {
      return;
    }
    try (Xdb v4 = current.ipv4();
            Xdb v6 = current.ipv6()) {
      databases = null;
    }
    catch (IOException e) {
      throw new IllegalStateException("Cannot close ip2region database", e);
    }
  }

  /**
   * 加载随库打包的 {@code classpath:ip2region_v4.xdb} 和 {@code classpath:ip2region_v6.xdb}。
   *
   * @return 使用内存缓存的双协议查询器
   * @throws IllegalArgumentException 内置数据库格式无效或版本不匹配
   * @throws IllegalStateException 无法读取内置数据库
   */
  public static IpSearcher forDefaultResourceLocation() {
    return forDefaultResourceLocation(CachePolicy.MEMORY);
  }

  /**
   * 使用同一种缓存策略加载随库打包的 IPv4 和 IPv6 数据库。
   * 如果 classpath 资源位于 JAR 中，文件直读和向量索引缓存会将数据库复制到临时文件，
   * 并在 {@link #close()} 时删除。
   *
   * @param cachePolicy 两个数据库使用的缓存策略
   * @return 双协议查询器
   * @throws IllegalArgumentException 策略为空引用、数据库格式无效或版本不匹配
   * @throws IllegalStateException 无法读取数据库或创建所需的临时文件
   */
  public static IpSearcher forDefaultResourceLocation(CachePolicy cachePolicy) {
    return builder()
            .ipv4(new ClassPathResource(IPV4_LOCATION), cachePolicy)
            .ipv6(new ClassPathResource(IPV6_LOCATION), cachePolicy)
            .build();
  }

  /**
   * 根据缓存策略打开单个版本的数据库文件。
   *
   * @param db xdb 文件路径
   * @param cachePolicy 缓存策略
   * @return 单协议查询器
   * @throws IllegalArgumentException 参数为空引用或数据库格式无效
   * @throws IllegalStateException 无法读取文件
   */
  public static IpSearcher forFile(String db, CachePolicy cachePolicy) {
    Assert.notNull(db, "db file is required");
    return forFile(new File(db), cachePolicy);
  }

  /**
   * 根据缓存策略打开单个版本的数据库文件。
   *
   * @param db xdb 文件
   * @param cachePolicy 缓存策略
   * @return 单协议查询器
   * @throws IllegalArgumentException 参数为空引用或数据库格式无效
   * @throws IllegalStateException 无法读取文件
   */
  public static IpSearcher forFile(File db, CachePolicy cachePolicy) {
    Assert.notNull(db, "db file is required");
    Database database = new Database(new FileSystemResource(db), cachePolicy);
    return forDatabase(database.open(null));
  }

  /**
   * 从缓冲区的副本加载单个版本的数据库。
   *
   * @param contentBuffer 完整的 xdb 数据
   * @return 单协议查询器
   * @throws IllegalArgumentException 缓冲区为空引用或数据库格式无效
   */
  public static IpSearcher forBuffer(byte[] contentBuffer) {
    Assert.notNull(contentBuffer, "db content buffer is required");
    return forDatabase(Xdb.inMemory(contentBuffer.clone(), null));
  }

  /**
   * 从资源加载单个版本的数据库到内存。
   *
   * @param resource xdb 资源，可以来自 classpath、本地文件或远程地址
   * @return 单协议查询器
   * @throws IllegalArgumentException 资源参数为空引用或数据库格式无效
   * @throws IllegalStateException 无法读取资源
   */
  public static IpSearcher forResource(Resource resource) {
    Database database = new Database(resource, CachePolicy.MEMORY);
    return forDatabase(database.open(null));
  }

  private static IpSearcher forDatabase(Xdb xdb) {
    if (xdb.version == Xdb.Version.IPv4) {
      return create(xdb, null);
    }
    return create(null, xdb);
  }

  private static IpSearcher create(@Nullable Xdb ipv4, @Nullable Xdb ipv6) {
    if ((ipv4 != null && ipv4.isFileBacked()) || (ipv6 != null && ipv6.isFileBacked())) {
      return new FileIpSearcher(ipv4, ipv6);
    }
    return new MemoryIpSearcher(ipv4, ipv6);
  }

  /**
   * 创建配置构建器。未指定数据库的地址版本不会启用。
   *
   * @return 一个尚未配置数据库的构建器
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * xdb 缓存策略。文件直读和向量索引缓存使用本地文件，JAR 内的 classpath 资源使用临时副本。
   */
  public enum CachePolicy {

    /**
     * 将整个 xdb 文件加载到内存。
     */
    MEMORY,

    /**
     * 将向量索引加载到内存，其余部分按需从文件读取。
     */
    VECTOR_INDEX,

    /**
     * 按需从文件读取索引和数据。
     */
    FILE
  }

  /**
   * 分别配置 IPv4、IPv6 数据库及其缓存策略。
   */
  public static final class Builder {

    private @Nullable Database ipv4;

    private @Nullable Database ipv6;

    private Builder() {
    }

    /**
     * 配置全量内存缓存的 IPv4 数据库。
     *
     * @param resource IPv4 xdb 资源
     * @return 当前构建器
     */
    public Builder ipv4(Resource resource) {
      return ipv4(resource, CachePolicy.MEMORY);
    }

    /**
     * 配置 IPv4 数据库及其缓存策略。
     *
     * @param resource IPv4 xdb 资源；文件模式支持本地文件和 classpath 资源
     * @param cachePolicy 缓存策略
     * @return 当前构建器
     */
    public Builder ipv4(Resource resource, CachePolicy cachePolicy) {
      ipv4 = new Database(resource, cachePolicy);
      return this;
    }

    /**
     * 配置全量内存缓存的 IPv6 数据库。
     *
     * @param resource IPv6 xdb 资源
     * @return 当前构建器
     */
    public Builder ipv6(Resource resource) {
      return ipv6(resource, CachePolicy.MEMORY);
    }

    /**
     * 配置 IPv6 数据库及其缓存策略。
     *
     * @param resource IPv6 xdb 资源；文件模式支持本地文件和 classpath 资源
     * @param cachePolicy 缓存策略
     * @return 当前构建器
     */
    public Builder ipv6(Resource resource, CachePolicy cachePolicy) {
      ipv6 = new Database(resource, cachePolicy);
      return this;
    }

    /**
     * 打开已配置的数据库，至少需要指定一个版本。
     *
     * @return 根据地址版本自动分流的查询器
     * @throws IllegalArgumentException 数据库格式无效或与配置的地址版本不匹配
     * @throws IllegalStateException 未配置或无法读取数据库
     */
    public IpSearcher build() {
      Database v4 = ipv4;
      Database v6 = ipv6;
      if (v4 == null && v6 == null) {
        throw new IllegalStateException("At least one ip2region database is required");
      }
      Xdb xdb4 = v4 == null ? null : v4.open(Xdb.Version.IPv4);
      try {
        Xdb xdb6 = v6 == null ? null : v6.open(Xdb.Version.IPv6);
        return create(xdb4, xdb6);
      }
      catch (RuntimeException | Error e) {
        if (xdb4 != null) {
          xdb4.closeAfterFailure(e);
        }
        throw e;
      }
    }
  }

  private record Database(Resource resource, CachePolicy cachePolicy) {

    Database {
      Assert.notNull(resource, "db resource is required");
      Assert.notNull(cachePolicy, "cache policy is required");
    }

    Xdb open(Xdb.@Nullable Version expectedVersion) {
      try {
        return switch (cachePolicy) {
          case MEMORY -> Xdb.inMemory(resource.getContentAsByteArray(), expectedVersion);
          case VECTOR_INDEX, FILE -> openFile(expectedVersion);
        };
      }
      catch (IOException e) {
        throw new IllegalStateException("Cannot read ip2region db resource: " + resource, e);
      }
      catch (IllegalArgumentException e) {
        throw new IllegalArgumentException("Invalid ip2region db resource " + resource + ": " + e.getMessage(), e);
      }
    }

    private Xdb openFile(Xdb.@Nullable Version expectedVersion) throws IOException {
      boolean cacheVector = cachePolicy == CachePolicy.VECTOR_INDEX;
      if (resource instanceof ClassPathResource classPathResource && !classPathResource.isFile()) {
        return Xdb.openTemporaryFile(classPathResource, expectedVersion, cacheVector);
      }
      return Xdb.openFile(resource.getFile(), expectedVersion, cacheVector);
    }
  }

  static final class MemoryIpSearcher extends IpSearcher {

    private MemoryIpSearcher(@Nullable Xdb ipv4, @Nullable Xdb ipv6) {
      super(ipv4, ipv6);
    }

    @Override
    <T> @Nullable T executeLookup(Xdb xdb, byte[] address, Lookup<T> lookup) throws IOException {
      return lookup.apply(xdb, address);
    }
  }

  static final class FileIpSearcher extends IpSearcher {

    private FileIpSearcher(@Nullable Xdb ipv4, @Nullable Xdb ipv6) {
      super(ipv4, ipv6);
    }

    @Override
    <T> @Nullable T executeLookup(Xdb xdb, byte[] address, Lookup<T> lookup) throws IOException {
      if (!xdb.isFileBacked()) {
        return lookup.apply(xdb, address);
      }
      synchronized(xdb) {
        requireOpen();
        return lookup.apply(xdb, address);
      }
    }
  }

  private record Databases(@Nullable Xdb ipv4, @Nullable Xdb ipv6) {
  }

  @FunctionalInterface
  private interface Lookup<T> {

    @Nullable
    T apply(Xdb xdb, byte[] address) throws IOException;
  }

}
