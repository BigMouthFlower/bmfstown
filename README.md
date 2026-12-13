# BMF's Town —— BMF 的城镇

当前开发版本：**v0.19.6**。适用 Minecraft Java 版 1.21.1、NeoForge 21.1.x。此版本同步源码与玩家 Wiki，不提供 GitHub Release 或公开 JAR。

本版更新了镇民面板和城镇手册。可固定常用城镇，在未向局域网开放的单人世界中为城镇拍摄封面。工人、炼金术士、烟火工匠和石匠分别积累专业经验，图书馆教学也会根据所授技能选取台词。

BMF’s Town 是一个镇民生活模组。玩家划定城镇、接纳过客、划出住宅和工作区，并为镇民提供食物与工作设施。镇民会按作息进食、睡觉、工作和休闲。习惯、性格、喜好、工作和同伴会以不同方式影响他们。

## 从哪里开始

| 想做什么 | 文档 |
|---|---|
| 建一个镇，接纳第一位镇民 | [玩家百科首页](https://github.com/BigMouthFlower/bmfstown/wiki) |
| 查心情、想法、台词、个人故事或城镇纪事 | [事件一览](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%B8%80%E8%A7%88) |
| 看职业、工作、知识书、配置和命令 | [玩家百科目录](https://github.com/BigMouthFlower/bmfstown/wiki#%E7%99%BE%E7%A7%91) |
| 了解版本变动 | [项目更新日志](CHANGELOG.md) |

## 本版内容：外镇、伴宠与镇民社交

- 在城镇手册的「外交」页了解外镇，接待来访者并与商队交易。镇民可收养猫、狼、鹦鹉、兔或狐狸等伴宠。
- 广场、酒馆和营火旁的镇民可以实际对答，好友可以当面邀请结伴消遣。初次相识只写双方个人故事；正式结友才写城镇纪事并通知相关玩家。
- 镇民台词默认显示为屏幕底部字幕，也可用头顶气泡或关闭即时显示。方向箭头指向发言者，按 **V** 回看本次连接中听到的台词。详见 [Wiki：台词](https://github.com/BigMouthFlower/bmfstown/wiki/%E5%8F%B0%E8%AF%8D)。

更新已有世界前建议备份。联机时请让客户端与服务端使用同一版模组。

## 构建与开发

模组 ID 为 `bmfstown`，主包为 `com.bmf.bmfstown`，需要 JDK 21。

```powershell
.\gradlew.bat runClient
.\gradlew.bat check eventCatalog jar
.\gradlew.bat runGameTestServer
```

玩家条目与[事件体系开发指南](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%BD%93%E7%B3%BB%E5%BC%80%E5%8F%91%E6%8C%87%E5%8D%97)独立演进。
