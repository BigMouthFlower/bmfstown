# BMF's Town —— BMF 的城镇

当前开发版本：**v0.20.15**。适用 Minecraft Java 版 1.21.1、NeoForge 21.1.x。此版本同步源码与玩家 Wiki，不提供 GitHub Release 或公开 JAR。

外镇学者可以来访、研读馆藏、留下抄本，也会把在本镇抄写的书带回故乡。镇民的步行、疾跑、游泳和劳动都会增加消耗度，困难难度下长期缺粮可能饿死。

镇民有九条性格轴。有人喜欢在广场与同伴相处，有人更愿意独坐看雨；爱不爱开口则由表达欲另行影响。镇民可以回忆亲历的事情，与同伴聊起经历，或日后向亲历者追问。

BMF’s Town 是一个镇民生活模组。玩家划定城镇、接纳过客、划出住宅和工作区，并为镇民提供食物与工作设施。镇民会按作息进食、睡觉、工作和休闲。习惯、性格、喜好、工作和同伴会以不同方式影响他们。

## 从哪里开始

| 想做什么 | 文档 |
|---|---|
| 建一个镇，接纳第一位镇民 | [玩家百科首页](https://github.com/BigMouthFlower/bmfstown/wiki) |
| 查心情、想法、台词、个人故事或城镇纪事 | [事件一览](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%B8%80%E8%A7%88) |
| 看职业、工作、知识书、配置和命令 | [玩家百科目录](https://github.com/BigMouthFlower/bmfstown/wiki#%E7%99%BE%E7%A7%91) |
| 了解版本变动 | [项目更新日志](CHANGELOG.md) |

## 本版内容

- 与商队交换时，天平显示付款是否备齐。酒吧菜单板和菜单书共用一份酒单。铁匠委托可核对多件装备的报价，石匠委托可预览墙面或路面的效果。刻碑前可在名册旁预览碑文。
- 城镇手册、镇民手账、外交公文夹和簿记台换用新界面。点外镇档案上的信封可读历史与往来，从手册的「管理」可直接打开簿记台。
- 恐怖内容按世界保存，未选择时保持关闭。开启后，即使没读过手记，也可能在林间、矿道或开箱时遇见《雾中人》。
- 管理员可用城镇调试钥匙管理指定城镇。开启恐怖内容后，还可预览发光地衣和日食对生物的影响。
- 修复战士骑马、骑狗追敌时仍沿用镇民步行速度的问题。

详见[完整更新日志](https://github.com/BigMouthFlower/bmfstown/wiki/更新日志#v02014)。

更新已有世界前建议备份。联机时请让客户端与服务端使用同一版模组。

## 构建与开发

模组 ID 为 `bmfstown`，主包为 `com.bmf.bmfstown`，需要 JDK 21。

```powershell
.\gradlew.bat runClient
.\gradlew.bat check eventCatalog jar
.\gradlew.bat runGameTestServer
```

玩家条目与[事件体系开发指南](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%BD%93%E7%B3%BB%E5%BC%80%E5%8F%91%E6%8C%87%E5%8D%97)独立演进。
