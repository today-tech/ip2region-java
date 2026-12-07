# 仓库工作说明

- 这是一个单模块 Maven Java 库，编译目标为 Java 17；仓库没有 Maven Wrapper，执行命令前需确保本机安装 JDK 17+ 和 Maven。
- 生产代码位于 `src/main/java/infra/ip2region`，测试位于 `src/test/java/infra/ip2region`。
- 新建 Java 源文件参照 `IpLocation.java` 添加版权和许可证头，并在类的 Javadoc 中标注 `@author`；保留上游文件的原有版权声明。
- `IpSearcher.forDefaultResourceLocation()` 读取随库打包的 `ip2region_v4.xdb` 和 `ip2region_v6.xdb`；`find(String)` 返回可空的 `IpLocation`，`search(String)` 返回原始 `|` 分隔结果。修改查询实现时验证这些入口。
- 包启用了 JSpecify `@NullMarked`；修改 API 时保留现有的 `@Nullable` 语义。`IpSearcher` 的实现是线程安全的，调用方通常应复用同一个实例。

## 构建与测试

- 编译：`mvn -DskipTests compile`。
- 完整测试：`mvn test`；单个测试类：`mvn -Dtest=IpSearcherTests test`；单个测试方法可用 `mvn -Dtest=IpSearcherTests#local test`。
- xdb 3.0 测试使用 `src/test/resources/fixtures` 中的上游 IPv4/IPv6 样本，不需要联网下载数据库。
- `pom.xml` 没有配置独立的 lint、formatter 或 codegen 步骤；不要臆造额外的校验命令。构建输出在 `target/`，该目录已被忽略。

## 发布与坐标

- `main` 推送发布快照；与 POM 版本匹配的 `v<版本号>` 标签触发正式版上传。发版前置条件和 secrets 见 [README 的发布章节](README.md#发布到-maven-central)。本地构建验证使用 `mvn clean verify`。

## 提交信息（参考 https://gitmoji.dev）

- 使用 Gitmoji **短代码**开头，格式为 `:bug: 修复……`；依据提交的主要意图选择类型，而非根据是否含测试文件、是否来自上游来选。常见类型速查：
    - 行为：`:bug:` 缺陷修复；`:ambulance:` 紧急热修；`:sparkles:` 新功能；`:zap:` 性能；`:recycle:` 重构；`:boom:` 不兼容变更；`:t-rex:` 向后兼容；`:adhesive_bandage:` 小范围非关键修复。
    - 质量：`:white_check_mark:` 仅新增/修改通过的测试；`:test_tube:` 增加预期失败的测试；`:rotating_light:` 修复编译或 lint 警告；`:lock:` 安全/隐私修复；`:goal_net:` 错误捕获；`:safety_vest:` 校验；
      `:thread:` 并发。
    - 内容：`:memo:` 文档；`:art:` 代码结构/格式；`:pencil2:` 拼写；`:speech_balloon:` 文案/字面量；`:bulb:` 源码注释；`:globe_with_meridians:` 国际化；`:label:` 类型；`:loud_sound:` 添加日志；`:mute:` 删除日志。
    - 工程：`:wrench:` 配置；`:hammer:` 开发脚本；`:construction_worker:` CI 配置；`:green_heart:` 修复 CI；`:heavy_plus_sign:` 添加依赖；`:heavy_minus_sign:` 删除依赖；`:arrow_up:` 升级依赖；`:arrow_down:`
      降级依赖；`:pushpin:` 固定依赖版本；`:bricks:` 基础设施；`:technologist:` 开发体验。
    - 维护：`:fire:` 删除代码/文件；`:coffin:` 删除死代码；`:wastebasket:` 标记弃用；`:truck:` 移动/重命名；`:package:` 构建产物/包；`:page_facing_up:` 许可证；`:see_no_evil:` `.gitignore`；`:rewind:` 回滚；
      `:twisted_rightwards_arrows:` 合并。
    - 特定领域按实际变更选择：`:alien:` 外部 API 变更适配；`:building_construction:` 架构；`:necktie:` 业务逻辑；`:card_file_box:` 数据库；`:passport_control:` 授权；`:wheelchair:` 无障碍；
      `:children_crossing:` 易用性；`:iphone:` 响应式设计；`:airplane:` 离线；`:triangular_flag_on_post:` 特性开关；`:stethoscope:` 健康检查；`:chart_with_upwards_trend:` 分析/跟踪；`:mag:` SEO；`:seedling:`
      种子数据。
    - 其他场景：`:rocket:` 部署；`:bookmark:` 版本标签；`:tada:` 项目初始化；`:construction:` 进行中；`:lipstick:` UI 样式；`:bento:` 素材；`:camera_flash:` 快照；`:clown_face:` mock；`:egg:` 彩蛋；`:alembic:`
      实验；`:monocle_face:` 数据探索；`:busts_in_silhouette:` 贡献者；`:money_with_wings:` 赞助设施；`:dizzy:` 动画；`:beers:` / `:poop:` 属于非正式语义，不用于正常移植提交。
- 中文主题用一个动宾短句说清 **实际行为变化**，避免“同步上游”“迁移测试”之类过程描述。正文只在需要说明触发条件、修复机制、兼容取舍或上游溯源时补充，避免重复主题；不要写“逐项迁移上游
  BeanWrapperAutoGrowingTests 的……；infra-beans 对应测试全类通过”一类测试报告。
- 若上游原测试或文档与代码一同提交，以生产行为为主题；仅测试或仅文档的独立提交才分别用 `:white_check_mark:` 或 `:memo:`。测试映射、运行命令及结果集中写入批末归档，不塞进每个提交正文。代码、原测试及适用中文文档优先放在同一个目标提交，不人为拆分凑数。
- 提交信息可以按照上游的来，但是要保证中文
