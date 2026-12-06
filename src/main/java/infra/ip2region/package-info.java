/**
 * 使用 xdb 数据库离线查询 IPv4 和 IPv6 地址的地理位置。
 * <p>
 * 从 {@link infra.ip2region.IpSearcher#forDefaultResourceLocation()} 开始使用内置数据库，
 * 或通过 {@link infra.ip2region.IpSearcher.Builder} 为各协议指定数据源和缓存策略。
 * 查询器可跨线程复用，使用完毕后应关闭。查询无匹配记录时返回 {@code null}。
 */
@NullMarked
package infra.ip2region;

import org.jspecify.annotations.NullMarked;
