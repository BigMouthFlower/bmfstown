# BMF's Town —— BMF 的城镇

当前开发版本：**v0.19.9**。适用 Minecraft Java 版 1.21.1、NeoForge 21.1.x。此版本同步源码与玩家 Wiki，不提供 GitHub Release 或公开 JAR。

镇民会在日常相处中逐渐熟悉，谈起亲历的事情，并在广场切磋前站好位置、发出预告。头顶图标可区分工作、阅读、等待与围观。

BMF’s Town 是一个镇民生活模组。玩家划定城镇、接纳过客、划出住宅和工作区，并为镇民提供食物与工作设施。镇民会按作息进食、睡觉、工作和休闲。习惯、性格、喜好、工作和同伴会以不同方式影响他们。

## 从哪里开始

| 想做什么 | 文档 |
|---|---|
| 建一个镇，接纳第一位镇民 | [玩家百科首页](https://github.com/BigMouthFlower/bmfstown/wiki) |
| 查心情、想法、台词、个人故事或城镇纪事 | [事件一览](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%B8%80%E8%A7%88) |
| 看职业、工作、知识书、配置和命令 | [玩家百科目录](https://github.com/BigMouthFlower/bmfstown/wiki#%E7%99%BE%E7%A7%91) |
| 了解版本变动 | [项目更新日志](CHANGELOG.md) |

## 本版内容：镇民生活、簿记台与广场切磋

- [镇民行为](https://github.com/BigMouthFlower/bmfstown/wiki/%E9%95%87%E6%B0%91%E8%A1%8C%E4%B8%BA)与[镇民行为图标](https://github.com/BigMouthFlower/bmfstown/wiki/%E9%95%87%E6%B0%91%E8%A1%8C%E4%B8%BA%E5%9B%BE%E6%A0%87)说明工作、休息、社交和可见状态。
- [镇民社交与外镇来访](https://github.com/BigMouthFlower/bmfstown/wiki/%E9%95%87%E6%B0%91%E7%A4%BE%E4%BA%A4%E4%B8%8E%E5%A4%96%E9%95%87%E6%9D%A5%E8%AE%BF)：熟悉和友谊分开记录。镇民可以结伴、交流真实经历，或日后向亲历者追问。
- [切磋](https://github.com/BigMouthFlower/bmfstown/wiki/%E5%88%87%E7%A3%8B)：默认准备 7 秒，同镇同维度玩家可听预告，并用可选方向字幕找到场地；实际目击才会形成围观谈资。
- [簿记台](https://github.com/BigMouthFlower/bmfstown/wiki/%E7%B0%BF%E8%AE%B0%E5%8F%B0)提供查库存和管理订单的方块入口。固定生产工位及站位互斥，馆内借书须到位且视线无遮挡。

更新已有世界前建议备份。联机时请让客户端与服务端使用同一版模组。

## 构建与开发

模组 ID 为 `bmfstown`，主包为 `com.bmf.bmfstown`，需要 JDK 21。

```powershell
.\gradlew.bat runClient
.\gradlew.bat check eventCatalog jar
.\gradlew.bat runGameTestServer
```

玩家条目与[事件体系开发指南](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%BD%93%E7%B3%BB%E5%BC%80%E5%8F%91%E6%8C%87%E5%8D%97)独立演进。
