# BMF's Town —— BMF 的城镇

当前开发版本：**v0.19.3**。适用 Minecraft Java 版 1.21.1、NeoForge 21.1.x。此版本同步源码与玩家 Wiki，不提供 GitHub Release 或公开 JAR。

BMF’s Town 是一个镇民生活模组。玩家划定城镇、接纳过客、划出住宅和工作区，并为镇民提供食物与工作设施。镇民会按作息进食、睡觉、工作和休闲。习惯、性格、喜好、工作和同伴会以不同方式影响他们。

## 从哪里开始

| 想做什么 | 文档 |
|---|---|
| 建一个镇，接纳第一位镇民 | [玩家百科首页](https://github.com/BigMouthFlower/bmfstown/wiki) |
| 查心情、想法、气泡、个人故事或城镇纪事 | [事件一览](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%B8%80%E8%A7%88) |
| 看职业、工作、知识书、配置和命令 | [玩家百科目录](https://github.com/BigMouthFlower/bmfstown/wiki#%E7%99%BE%E7%A7%91) |
| 了解版本变动 | [项目更新日志](CHANGELOG.md) |

## 本版内容

- 镇民在广场或酒馆可以实际对答。相识和友谊要看双方是否回应、不同日期是否交流及共同活动；同时在场不等于成为朋友。
- 履历里的「经历」按日期查事实；「故事」可按生平、人际、职业或城镇查看。人际页分别呈现「平日相处」和「往事」。已刻写的墓碑可在权限允许时读取该次死亡截至当时的个人故事。
- 有正式性格欣赏的旧镇民保留原有项目，缺失者会一次性补足。原有核心喜好、职业和镇史不因浏览发生变化。
- 玩家百科重查事件、心情、特性、喜好、交友、知识和历史的实际条件、默认数值及例外。

更新已有世界前建议备份。联机时请让客户端与服务端使用同一版模组。

## 构建与开发

模组 ID 为 `bmfstown`，主包为 `com.bmf.bmfstown`，需要 JDK 21。

```powershell
.\gradlew.bat runClient
.\gradlew.bat check eventCatalog jar
.\gradlew.bat runGameTestServer
```

玩家条目与[事件体系开发指南](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%BD%93%E7%B3%BB%E5%BC%80%E5%8F%91%E6%8C%87%E5%8D%97)独立演进。历史的[需求分析说明书](docs/需求分析说明书_v0.9.md)与[开发备忘](docs/bmfstown-wiki.md)可能保留早期设计，不作为现行玩法数值的依据。
