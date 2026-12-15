# BMF's Town —— BMF 的城镇

当前开发版本：**v0.20.0**。适用 Minecraft Java 版 1.21.1、NeoForge 21.1.x。此版本同步源码与玩家 Wiki，不提供 GitHub Release 或公开 JAR。

镇民有九条性格轴。有人喜欢在广场与同伴相处，有人更愿意独坐看雨；爱不爱开口则由表达欲另行影响。镇民可以回忆亲历的事情，与同伴聊起经历，或日后向亲历者追问。

BMF’s Town 是一个镇民生活模组。玩家划定城镇、接纳过客、划出住宅和工作区，并为镇民提供食物与工作设施。镇民会按作息进食、睡觉、工作和休闲。习惯、性格、喜好、工作和同伴会以不同方式影响他们。

## 从哪里开始

| 想做什么 | 文档 |
|---|---|
| 建一个镇，接纳第一位镇民 | [玩家百科首页](https://github.com/BigMouthFlower/bmfstown/wiki) |
| 查心情、想法、台词、个人故事或城镇纪事 | [事件一览](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%B8%80%E8%A7%88) |
| 看职业、工作、知识书、配置和命令 | [玩家百科目录](https://github.com/BigMouthFlower/bmfstown/wiki#%E7%99%BE%E7%A7%91) |
| 了解版本变动 | [项目更新日志](CHANGELOG.md) |

## 本版内容：镇民性格、记忆与日常交往

- [喜好与性格](https://github.com/BigMouthFlower/bmfstown/wiki/%E5%96%9C%E5%A5%BD%E4%B8%8E%E6%80%A7%E6%A0%BC)与[特性](https://github.com/BigMouthFlower/bmfstown/wiki/%E7%89%B9%E6%80%A7)：九条性格轴影响工作、作息、交往和表达；仁慈、残暴、攀比和同理心属于特性。
- [镇民行为](https://github.com/BigMouthFlower/bmfstown/wiki/%E9%95%87%E6%B0%91%E8%A1%8C%E4%B8%BA)：空闲时可以独处、散步、在水边休息或观察环境；坐着交谈时会在合理角度内转向同伴。
- [台词](https://github.com/BigMouthFlower/bmfstown/wiki/%E5%8F%B0%E8%AF%8D)与[镇民社交与外镇来访](https://github.com/BigMouthFlower/bmfstown/wiki/%E9%95%87%E6%B0%91%E7%A4%BE%E4%BA%A4%E4%B8%8E%E5%A4%96%E9%95%87%E6%9D%A5%E8%AE%BF)：闲聊、经历分享和隔日追问按同一规则结算。熟悉不等于友谊；只要彼此真实交流，持续由一方开场也能结友。
- [城镇纪事与个人经历](https://github.com/BigMouthFlower/bmfstown/wiki/%E5%9F%8E%E9%95%87%E7%BA%AA%E4%BA%8B%E4%B8%8E%E4%B8%AA%E4%BA%BA%E7%BB%8F%E5%8E%86)：短期谈资和永久经历分别保留。附近玩家仍能按个人设置看即时台词，有权限的玩家也可以回看城镇的对话记录。

更新已有世界前建议备份。联机时请让客户端与服务端使用同一版模组。

## 构建与开发

模组 ID 为 `bmfstown`，主包为 `com.bmf.bmfstown`，需要 JDK 21。

```powershell
.\gradlew.bat runClient
.\gradlew.bat check eventCatalog jar
.\gradlew.bat runGameTestServer
```

玩家条目与[事件体系开发指南](https://github.com/BigMouthFlower/bmfstown/wiki/%E4%BA%8B%E4%BB%B6%E4%BD%93%E7%B3%BB%E5%BC%80%E5%8F%91%E6%8C%87%E5%8D%97)独立演进。
