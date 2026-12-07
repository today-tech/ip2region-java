# Ip2region Java Implementation

![Java17](https://img.shields.io/badge/JDK-17+-success.svg)
[![GPLv3](https://img.shields.io/badge/License-GPLv3-blue.svg)](./LICENSE)
[![Author](https://img.shields.io/badge/Author-Harry_Yang-blue.svg)](https://github.com/TAKETODAY)
[![Codacy Badge](https://api.codacy.com/project/badge/Grade/22465e65998c41b38bcba4d8316da61a)](https://app.codacy.com/gh/today-tech/ip2region-java?utm_source=github.com&utm_medium=referral&utm_content=today-tech/ip2region-java&utm_campaign=Badge_Grade)

核心算法代码来自 [Ip2region](https://github.com/lionsoul2014/ip2region)

## 安装

```groovy
implementation 'cn.infra-tech:ip2region-java:1.0-SNAPSHOT'
```

```xml
<dependency>
  <groupId>cn.infra-tech</groupId>
  <artifactId>ip2region-java</artifactId>
  <version>1.0-SNAPSHOT</version>
</dependency>
```

## 数据库与双协议查询

`IpSearcher` 支持 IPv4 和 IPv6，调用 `search(String)` 或 `find(String)` 时自动按地址版本选择数据库。
JAR 内置两份完整数据库。`IpSearcher.forDefaultResourceLocation()` 开箱即可离线查询 IPv4 和 IPv6：

- `ip2region_v4.xdb`：IPv4 数据。
- `ip2region_v6.xdb`：IPv6 数据。

内置新版数据取自[上游快照](https://github.com/lionsoul2014/ip2region/tree/ac864b6e19012e68cbd45c7f6bdfb4a69898d78c/data)。
如需自行更新，可从上游 [`data` 目录](https://github.com/lionsoul2014/ip2region/tree/master/data) 下载新版文件，并通过构建器指定。

```java
import infra.core.io.ClassPathResource;
import infra.ip2region.IpLocation;
import infra.ip2region.IpSearcher;

try (IpSearcher searcher = IpSearcher.builder()
        .ipv4(new ClassPathResource("ip2region_v4.xdb"))
        .ipv6(new ClassPathResource("ip2region_v6.xdb"))
        .build()) {
    String ipv4Region = searcher.search("1.0.1.1");
    IpLocation ipv6Location = searcher.find("240e:3b7:3272:d8d0::1");
}
```

- 只需一个地址版本时，省略另一项即可。已有的 xdb 2.0 IPv4 文件仍可作为外部数据库加载。
- `forResource(Resource)`、`forFile(String/File)` 和 `forBuffer(byte[])` 从文件头自动识别单个数据库的协议版本。`builder()` 会校验配置版本与文件头是否匹配。支持 xdb 2.0（仅 IPv4）和使用 4 字节指针的 xdb 3.0（IPv4/IPv6）。
- `search` 返回数据库原始 `|` 分隔字符串。`find` 保留旧版的 `国家|区域|省份|城市|运营商` 映射；新版上游数据按 `国家|省份|城市|运营商[|国家代码]` 映射，`area` 为 `UNKNOWN`。`IpLocation` 仍将 `0` 映射为 `UNKNOWN`、`内网IP` 映射为 `LAN`。自定义 xdb 的字段不符合上述约定时，请用 `search` 自行处理。
- 无匹配记录时返回 `null`。地址非法、协议未配置或数据库版本不匹配时抛出 `IllegalArgumentException`；查询器已关闭时抛出 `IllegalStateException`。数据库打开、读取或关闭失败时抛出 `IpDatabaseException`（继承 `IllegalStateException`），并保留原始 `IOException`。仅接受 IP 字面量，不解析主机名、方括号或 IPv6 区域标识。

### 缓存策略

| 策略 | 行为 | 适用来源 |
| --- | --- | --- |
| `MEMORY`（默认） | 整个数据库加载到内存，查询时不读文件 | classpath、远程 `Resource`、本地文件或 `byte[]` |
| `VECTOR_INDEX` | 预加载 512 KiB 的向量索引，按需读取记录 | 本地文件或 classpath |
| `FILE` | 按需读取向量索引和记录 | 本地文件或 classpath |

使用 `IpSearcher.forDefaultResourceLocation(CachePolicy.VECTOR_INDEX)` 可为两个内置数据库指定相同策略。文件模式会把 JAR 内的数据库复制到临时文件，`close()` 时删除。
需要为两个数据库分别设置策略时可用构建器。单文件也可以用 `IpSearcher.forFile("data/ip2region_v6.xdb", CachePolicy.FILE)` 打开。
同一个实例支持并发查询。内存查询不加锁；文件模式为每个协议复用一个文件句柄，同一数据库的文件查询串行执行。`close()` 停止接受新查询并等待在途文件查询结束；已开始的内存查询仍可完成。使用中的数据库文件不要原地修改。
使用 GraalVM Native Image 时，库会注册这两个 classpath 资源；自定义路径应由应用注册资源提示。

## 最佳实践

### 静态工具类方式

```java
// 应用里有多处会用到搜索则可以使用一个静态工具类来调用
// 默认加载两个数据库到内存，全局共享一个实例即可

public abstract class IpUtils {

  private static final IpSearcher ipSearcher = IpSearcher.forDefaultResourceLocation();

  public static String search(String ip) {
    return ipSearcher.search(ip);
  }

  public static IpLocation find(String ip) {
    return ipSearcher.find(ip);
  }

}
```

### 依赖注入方式

```java
// 方式一

/**
 * 声明自己的API（也可以按需面向接口）到 IoC 容器，该方法可维护性更强
 */
@Component
public class IpSearcherOperations {

  static final IpSearcher ipSearcher = IpSearcher.forDefaultResourceLocation();
  // static final IpSearcher ipSearcher = IpSearcher.forResource(new ClassPathResource("ip2region_v4.xdb"));

  public String search(String ip) {
    return ipSearcher.search(ip);
  }

  public IpLocation find(String ip) {
    return ipSearcher.find(ip);
  }

}

// 调用

/**
 * 调用端直接使用依赖注入
 */
@Component
public class Client {

  final IpSearcherOperations operations;

  Client(IpSearcherOperations operations) {
    this.operations = operations;
  }

  public void test() {
    String ip = "1.1.1.1";
    // String result = operations.search(ip);
    IpLocation ipLocation = operations.find(ip);
    if (ipLocation != null) {
      model.setIpCountry(ipLocation.country());
      model.setIpProvince(ipLocation.province());
      model.setIpCity(ipLocation.city());
      model.setIpArea(ipLocation.area());
      model.setIpIsp(ipLocation.isp());
    }
  }
}

// 方式二

/**
 * 直接声明 IpSearcher 组件，该方法代码更少可维护性不强
 */
@Configuration
public class AppConfig {

  @Bean
  static IpSearcher ipSearcher() {
    return IpSearcher.forDefaultResourceLocation();
  }

}

/**
 * 调用端直接使用依赖注入
 */
@Component
public class Client {

  final IpSearcher ipSearcher;

  Client(IpSearcher ipSearcher) {
    this.ipSearcher = ipSearcher;
  }

  public void test() {
    String ip = "1.1.1.1";
    // String result = ipSearcher.search(ip);
    IpLocation ipLocation = ipSearcher.find(ip);
    if (ipLocation != null) {
      model.setIpCountry(ipLocation.country());
      model.setIpProvince(ipLocation.province());
      model.setIpCity(ipLocation.city());
      model.setIpArea(ipLocation.area());
      model.setIpIsp(ipLocation.isp());
    }
  }
}

```

## 发布到 Maven Central

`main` 分支推送时，[快照工作流](.github/workflows/deploy-snapshots.yml) 使用现有的 `SNAPSHOTS_USERNAME`、`SNAPSHOTS_TOKEN` 发布 `-SNAPSHOT` 版本。

正式发布前，在 `pom.xml` 中设置不带 `-SNAPSHOT` 的项目版本，并将 `infra.version` 更新为 Maven Central 上可解析的 `cn.infra-tech` 正式版本。当前 Infra 依赖仍为 SNAPSHOT，`release` profile 会拦截正式发布。用 `mvn clean verify -P release` 在本地检查发布构建；该命令需要本地 GPG 签名密钥。

[正式发布工作流](.github/workflows/deploy-release.yml) 由与 POM 版本匹配的 `v<版本号>` 标签触发。它会签名并上传主 JAR、源码 JAR、Javadoc JAR 和 POM。上传验证通过后，在 [Central Portal](https://central.sonatype.com/publishing/deployments) 手动确认发布。

正式发布工作流需要以下 GitHub Actions secrets：

| Secret | 用途 |
| --- | --- |
| `CENTRAL_USERNAME` | Central Portal 用户令牌的用户名 |
| `CENTRAL_TOKEN` | Central Portal 用户令牌的密码 |
| `MAVEN_GPG_PRIVATE_KEY` | GPG 私钥（ASCII armored） |
| `MAVEN_GPG_PASSPHRASE` | GPG 私钥口令 |

## 🙏 鸣谢

本项目的诞生离不开以下项目：

* [Ip2region](https://github.com/lionsoul2014/ip2region) 核心算法代码
* [Jetbrains](https://www.jetbrains.com/?from=https://github.com/TAKETODAY/ip2region-java) 感谢 Jetbrains 提供免费开源授权

## 📄 开源协议

使用 [GPLv3](LICENSE) 开源协议
