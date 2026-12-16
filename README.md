# BMF's Town —— BMF 的城镇

当前开发版本：**v0.20.1**。适用 Minecraft Java 版 1.21.1、NeoForge 21.1.x。此版本同步源码与玩家 Wiki，不提供 GitHub Release 或公开 JAR。

镇民有九条性格轴。有人喜欢在广场与同伴相处，有人更愿意独坐看雨；爱不爱开口则由表达欲另行影响。镇民可以回忆亲历的事情，与同伴聊起经历，或日后向亲历者追问。

BMF’s Town 是一个镇民生活模组。玩家划定城镇、接纳过客、划出住宅和工作区，并为镇民提供食物与工作设施。镇民会按作息进食、睡觉、工作和休闲。习惯、性格、喜好、工作和同伴会以不同方式影响他们。

## 从哪里开始

| 想做什么 | 文档 |
|---|---|
| 建一个镇，接纳第一位镇民 | [玩家百科首页](https://github.com/BigMouthFlower/bmfstown/wiki) |
| 查心情、想法、台词、个人故事或城镇纪事 | [事件一览](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%B8%80%E8%A7%88) |
| 看职业、工作、知识书、配置和命令 | [玩家百科目录](https://github.com/BigMouthFlower/bmfstown/wiki#%E7%99%BE%E7%A7%91) |
| 了解版本变动 | [项目更新日志](CHANGELOG.md) |

## 本版内容：坐骑、外镇与城镇生活

- [马厩和骑手分配](https://github.com/BigMouthFlower/bmfstown/wiki/%E9%A9%AC%E5%8E%A9)：将驯服的成年马登记入厩，为本镇战士指定骑手；符合条件时可请商队送马。
- [敌对外镇与入侵](https://github.com/BigMouthFlower/bmfstown/wiki/%E6%95%8C%E5%AF%B9%E5%A4%96%E9%95%87%E4%B8%8E%E5%85%A5%E4%BE%B5)：与使者交涉、留意备战提醒，并可通过钟通知镇民避难。
- [特性](https://github.com/BigMouthFlower/bmfstown/wiki/%E7%89%B9%E6%80%A7)与[书](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%B9%A6)：舍己为人、口是心非等特性影响生活，学者写成的普通书保留正文与署名。
- [完整更新日志](https://github.com/BigMouthFlower/bmfstown/wiki/%E6%9B%B4%E6%96%B0%E6%97%A5%E5%BF%97#v0201)：查阅马匹登记、访客交易、抢夺、配置和旧档兼容。

更新已有世界前建议备份。联机时请让客户端与服务端使用同一版模组。

## 构建与开发

模组 ID 为 `bmfstown`，主包为 `com.bmf.bmfstown`，需要 JDK 21。

```powershell
.\gradlew.bat runClient
.\gradlew.bat check eventCatalog jar
.\gradlew.bat runGameTestServer
```

玩家条目与[事件体系开发指南](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%BD%93%E7%B3%BB%E5%BC%80%E5%8F%91%E6%8C%87%E5%8D%97)独立演进。
