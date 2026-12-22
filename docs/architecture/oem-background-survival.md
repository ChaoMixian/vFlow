# 国产 ROM 后台存活检查

关联保活审计 [#208](https://github.com/Chaomixian/vFlow/issues/208) 与引导页批次 [#210](https://github.com/Chaomixian/vFlow/issues/210)。

## 边界

本页只做状态展示与设置引导，不修改保活实现，不自动修改系统设置，不申请新的敏感权限。

- 电池优化状态来自 `PowerManager.isIgnoringBatteryOptimizations`。
- 厂商识别来自 `Build.MANUFACTURER` 与 `Build.BRAND`，统一在纯函数 `OemSurvivalGuide.forManufacturer` 中完成。
- 自启动、关联启动、后台弹出界面、省电策略和锁定后台无法可靠读取，页面只区分「已引导」与「未确认」，不宣称开关已开启。
- 设备厂商、品牌和包名不写入日志。

## 厂商矩阵

| 厂商 | 识别关键词 | 页面条目 | 首选跳转 |
|------|------------|----------|----------|
| 小米 / Redmi / POCO | `xiaomi`、`redmi`、`poco` | 自启动、关联启动、后台弹出界面、省电策略、锁定后台 | MIUI 安全中心自启动页 / 权限编辑页 / 省电管理页 |
| OPPO / realme / OnePlus | `oppo`、`realme`、`oneplus` | 自启动、关联启动、后台弹出界面、省电策略、锁定后台 | ColorOS 启动管理页 / 耗电管理页 |
| vivo / iQOO | `vivo`、`iqoo` | 自启动、关联启动、后台弹出界面、省电策略、锁定后台 | vivo 权限管理自启动页 / 后台耗电页 |
| 华为 / 荣耀 | `huawei`、`honor` | 自启动、关联启动、省电策略、锁定后台 | EMUI / MagicOS 应用启动管理页 / 电池管理页 |
| 其他厂商 | 无 | 省电策略 / 后台运行限制 | 通用电池优化 + 应用详情页 |

## 跳转与降级

每个 OEM 条目按候选顺序尝试 `startActivity`，全部包裹 `try/catch`。候选失败或系统没有对应页面时回退到 `ACTION_APPLICATION_DETAILS_SETTINGS`；电池优化先尝试 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`，再回退到电池优化列表和应用详情页。

「去设置」成功打开任意候选或应用详情页后，该条目记为「已引导」；用户手工找到设置后也可点「标记已引导」。这只是引导记录，不表示用户已开启开关。

## 手工验收

模拟器只能验证通用厂商文案、电池优化状态读取和设置页跳转；OEM 真机缺口需要在对应设备上确认：

1. MIUI / HyperOS：确认自启动页、权限编辑页和「无限制」省电策略可达。
2. ColorOS：确认启动管理页和「允许后台运行」可达；realme / OnePlus 可能存在差异。
3. OriginOS / Funtouch：确认自启动页、关联启动页和后台高耗电设置可达。
4. EMUI / MagicOS：确认应用启动管理页和「允许后台活动」可达。
5. 每个厂商均确认返回应用后「已引导」状态保留，且没有 FATAL。

系统版本、ROM 小版本和地区版本都可能改变 Activity 名称；跳转失败时应能落到应用详情页，而不是崩溃。
