# 架构治理进度

跟踪 Issue：[#171](https://github.com/Chaomixian/vFlow/issues/171)。

基线：审计提交 [`43cc2990`](https://github.com/Chaomixian/vFlow/commit/43cc2990175f935a63e08cbb709d05d4bbd5210a)；首批验证基准 [`a35bbe3a`](https://github.com/Chaomixian/vFlow/commit/a35bbe3a2c907a5093ed689443459591830bb282)。

## 批次表

| 批次 | Issue | PR | commit | 验证证据 | 状态 |
|------|-------|----|--------|----------|------|
| 1. WorkflowRepository 第一阶段 | [#170](https://github.com/Chaomixian/vFlow/issues/170) | [#172](https://github.com/Chaomixian/vFlow/pull/172) | [`a35bbe3a`](https://github.com/Chaomixian/vFlow/commit/a35bbe3a2c907a5093ed689443459591830bb282) | CI 通过；`:app:testDebugUnitTest` 743 项、0 失败；新增 7 项测试；`WorkflowStorageAccessTest` 静态门禁 | 已合并 |
| 2. 架构治理文档底座 | [#173](https://github.com/Chaomixian/vFlow/issues/173) | 本 PR（Closes #173） | 待合并 | `git diff --check`；文档链接与源码事实核对 | 进行中 |
| 3. ExecutionSession | 待建，跟踪 [#171](https://github.com/Chaomixian/vFlow/issues/171) | - | - | 待定 | planned |
| 4. ModuleCatalog + Trigger manifest | 待建，跟踪 [#171](https://github.com/Chaomixian/vFlow/issues/171) | - | - | 待定 | planned |
| 5. CoreManager 生命周期收敛 | 待建，跟踪 [#171](https://github.com/Chaomixian/vFlow/issues/171) | - | - | 待定 | planned |
| 6. App-Core Protocol | 待建，跟踪 [#171](https://github.com/Chaomixian/vFlow/issues/171) | - | - | 待定 | planned |

### 证据口径

- 批次 1 的可复核证据以 PR [#172](https://github.com/Chaomixian/vFlow/pull/172) 正文和仓库测试为准：743 项单测、0 失败，新增 read-your-writes、并发 save/delete/import、损坏数据保留、codec 一致性和直接 prefs 访问测试。
- Issue [#171](https://github.com/Chaomixian/vFlow/issues/171) 提到 vflow36 模拟器复制/冷启动持久化冒烟通过，但 PR [#172](https://github.com/Chaomixian/vFlow/pull/172) 正文写明未做设备/模拟器实测；两种说法不一致，本表不把模拟器冒烟列为已确认证据，待补可复核记录。

## 状态定义

| 状态 | 含义 |
|------|------|
| 已合并 | 代码、测试和防回归约束均已进入 `master` |
| 进行中 | 已开工，尚未合并 |
| planned | 已登记候选，尚未建立子 Issue 或排期 |
| 待决策 | 需要维护者先确认产品或兼容性取舍 |

## 待产品决策

以下事项来自 Issue [#171](https://github.com/Chaomixian/vFlow/issues/171)，未确认前不进入破坏性迁移：

1. Core TCP 绑定与认证：loopback-only / Unix-only / 保留 LAN + token。
2. Execution API 是否改为异步 job handle，是否保留旧响应字段。
3. 双向保活是否保留。
4. 工作流存储是否从 SharedPreferences 迁移到文件或 DB。
5. 外部模块 ID 冲突策略。
6. ActionModule 是否拆分执行/metadata/UI 契约。
7. ExecutionManager 公开 API 字段补齐或删除。
8. 日志保留与隐私策略。

## 更新规则

- 每批合并后更新对应行，填入真实 PR、commit 和可复核证据。
- 新候选先进入 [任务池](task-pool.md)，建立子 Issue 后再改为进行中。
- 涉及存储格式、协议、权限或公开 API 的批次必须先有 ADR 或产品决策记录。
