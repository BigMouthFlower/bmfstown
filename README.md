# BMF's Town —— BMF 的城镇

当前开发版本：**v0.19.7**。适用 Minecraft Java 版 1.21.1、NeoForge 21.1.x。此版本同步源码与玩家 Wiki，不提供 GitHub Release 或公开 JAR。

商队会带来出发地的特产。玩家可以混合交付同一类物资，交换前查看实际用量。镇公告栏可直接打开城镇纪事，酒吧菜单可挂在墙上或放在桌面上。

BMF’s Town 是一个镇民生活模组。玩家划定城镇、接纳过客、划出住宅和工作区，并为镇民提供食物与工作设施。镇民会按作息进食、睡觉、工作和休闲。习惯、性格、喜好、工作和同伴会以不同方式影响他们。

## 从哪里开始

| 想做什么 | 文档 |
|---|---|
| 建一个镇，接纳第一位镇民 | [玩家百科首页](https://github.com/BigMouthFlower/bmfstown/wiki) |
| 查心情、想法、台词、个人故事或城镇纪事 | [事件一览](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%B8%80%E8%A7%88) |
| 看职业、工作、知识书、配置和命令 | [玩家百科目录](https://github.com/BigMouthFlower/bmfstown/wiki#%E7%99%BE%E7%A7%91) |
| 了解版本变动 | [项目更新日志](CHANGELOG.md) |

## 本版内容：外镇物产、以物易物与城镇设施

- 外镇的物产取决于当地生物群系，商队的货单还受出发镇人口影响。每趟货物有限，剩余批数由玩家共享。
- 商队按食物、矿物或建材收取物资。同类材料可以混合交付；实付远超所需时，交换前会再次确认。
- 使用镇公告栏可翻阅所在城镇的纪事。酒吧菜单板与酒吧菜单书可在工作台互换，修改其中一处会同步到本镇的其他菜单。
- 图书馆补充多种技能的教学台词，格斗和警戒共用战士教学台词。

更新已有世界前建议备份。联机时请让客户端与服务端使用同一版模组。

## 构建与开发

模组 ID 为 `bmfstown`，主包为 `com.bmf.bmfstown`，需要 JDK 21。

```powershell
.\gradlew.bat runClient
.\gradlew.bat check eventCatalog jar
.\gradlew.bat runGameTestServer
```

玩家条目与[事件体系开发指南](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%BD%93%E7%B3%BB%E5%BC%80%E5%8F%91%E6%8C%87%E5%8D%97)独立演进。
