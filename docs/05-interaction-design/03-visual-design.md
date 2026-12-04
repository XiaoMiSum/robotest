# 软件测试平台——视觉设计

**文档版本**：V1.0  
**日期**：2026-09-23  
**状态**：已发布  

---

## 1. 设计目标

为软件测试平台定义统一的视觉体系，确保：

- 色彩与 **Element Plus 官方色板**同源（精确色值以 Element Plus `var.scss` 为准），自研样式与组件库颜色一致，降低维护成本。
- 导航摆脱 element-admin 既视感：**浅色白底顶栏 + 悬浮卡片侧栏 + 悬浮白卡内容区**。
- 状态标识（通过、失败、阻塞、未执行等）语义明确，一律**颜色 + 形状 + 文案三重编码**，不单靠颜色区分。
- 字体使用系统字体栈（不引外部字体），图标线条扁平化，阴影收敛低对比。
- 符合企业级产品的专业、稳重、高效定位。

**修订说明**（V1.0 原位修订）：原「专业蓝 + 管理端蓝灰 / 业务端蓝绿双色相」体系整体替换为 Element Plus 官方色板；深色侧栏改为浅色悬浮壳层，内容区布局采用方案 B（见 6）；缺陷「一般」由黄色改为信息灰、「轻微」由灰改绿（见 4.1 / 4.3）。视觉验收基准为项目原型 `prototype/`（纯静态资源，不参与前端构建）。

---

## 2. 色彩体系总览

### 2.1 主色——Element Plus Primary

品牌主色采用 Element Plus primary 蓝，**仅用于交互**：主按钮、链接、选中态、焦点提示；**不表达任何状态**（状态一律使用第 4 节语义色）。

| 色阶            | 色值        | EP 对应   | 用途            |
| ------------- | --------- | ------- | ------------- |
| Primary-50    | `#ECF5FF` | light-9 | 选中态浅底、浅色背景   |
| Primary-100   | `#C6E2FF` | light-7 | 图表辅助、渐变端点    |
| Primary-200   | `#A0CFFF` | light-5 | 图表辅助         |
| Primary-300   | `#8CC5FF` | light-4 | 图表辅助         |
| Primary-400   | `#79BBFF` | light-3 | 图表辅助         |
| Primary-500   | `#409EFF` | base    | **主色**：主按钮、链接、选中态 |
| Primary-600   | `#337ECC` | dark-2  | 按钮悬停态        |
| Primary-700   | `#337ECC` | dark-2  | 按钮按下态（EP 最深阶，同值复用） |

> Element Plus 无 Primary-800/900 更深阶，旧版对应色阶废除。

### 2.2 状态功能色——Element Plus 四功能色

| 名称      | 色值        | 强调档（dark-2） | 浅底（light-9） | 语义范围            |
| ------- | --------- | ----------- | ----------- | --------------- |
| Success | `#67C23A` | `#529B2E`   | `#F0F9EB`   | 通过 / 正常 / 轻微    |
| Warning | `#E6A23C` | `#B88230`   | `#FDF6EC`   | 警告 / 进行中 / 严重    |
| Danger  | `#F56C6C` | `#C45656`   | `#FEF0F0`   | 失败 / 致命 / 高风险；dark-2 兼作**阻塞**档 |
| Info    | `#909399` | —           | `#F4F4F5`   | 未执行 / 一般等中性信息   |

### 2.3 模式色相说明

旧版「管理端蓝灰 / 业务端蓝绿」独立色相**废除**：管理模式、空间模式、项目模式统一使用本文色板，模式差异由导航结构表达（见 6.3），不再引入独立色相。

---

## 3. 中性色体系

取 Element Plus text / border / fill 三级体系，用于文字、背景、边框、分割线等基础元素。

| 色阶           | 色值        | EP 对应             | 用途         |
| ------------ | --------- | ----------------- | ---------- |
| Neutral-0    | `#FFFFFF` | fill-blank        | 卡片、白底      |
| Neutral-25   | `#FAFAFA` | fill-lighter      | 表格行悬停      |
| Neutral-50   | `#F5F7FA` | fill-light        | 页面底、表头     |
| Neutral-100  | `#F0F2F5` | fill              | 斑马纹、块填充    |
| Neutral-200  | `#E4E7ED` | border-light      | 卡片描边、分割线   |
| Neutral-300  | `#DCDFE6` | border            | 输入框、按钮描边   |
| Neutral-400  | `#A8ABB2` | text-placeholder  | 占位文字、禁用文字  |
| Neutral-500  | `#909399` | text-secondary    | 次要文字       |
| Neutral-600  | `#606266` | text-regular      | 辅助文字       |
| Neutral-700  | `#606266` | text-regular      | 正文（与 600 同阶复用） |
| Neutral-800  | `#303133` | text-primary      | 主要文字       |
| Neutral-900  | `#303133` | text-primary      | 标题（与 800 同阶复用） |

> Element Plus text 层仅 5 阶、最深为 `#303133`；高位阶同值复用以保留层级语义，不自造更深色值。

---

## 4. 语义色体系

### 4.1 状态色

**三重编码原则**：状态一律「颜色 + 形状 + 文案」同时呈现（如彩色圆点 / 图标 + 色块 + “通过”字样），禁止仅靠颜色区分；蓝色不表达任何状态。

| 语义                  | 色值        | 浅底        | 边框色       | 典型状态                       |
| ------------------- | --------- | --------- | --------- | -------------------------- |
| 通过 / 正常 / 轻微        | `#67C23A` | `#F0F9EB` | `#C2E7B0` | 用例通过、账号启用、缺陷轻微            |
| 失败 / 致命 / 高风险        | `#F56C6C` | `#FEF0F0` | `#FBC4C4` | 用例失败、致命缺陷、P0              |
| 阻塞（danger dark-2 深档） | `#C45656` | `#F9EEEE` | `#E7BBBB` | 用例阻塞（与失败同相、以深浅区分）          |
| 警告 / 进行中 / 严重        | `#E6A23C` | `#FDF6EC` | `#F5DAB1` | 警告、执行中、严重缺陷、P1            |
| 未执行 / 待评审 / 停用 / 一般  | `#909399` | `#F4F4F5` | `#E4E7ED` | 未执行、待评审、账号停用、缺陷一般（信息灰）    |

> 原「暗黄档」废除：缺陷「一般」与「未执行」同用 EP info 灰，依赖文案 + 形状三重编码区分场景。
> 进行中徽标在信息灰与橙之间按语义取橙（进行中 = Warning 相），「未执行」取信息灰。

### 4.2 用例优先级色

| 优先级 | 色值        | 对应功能色   | 说明       |
| --- | --------- | ------- | -------- |
| P0  | `#F56C6C` | danger  | 红色，最高优先级 |
| P1  | `#E6A23C` | warning | 橙色，高优先级  |
| P2  | `#409EFF` | primary | 蓝色，中优先级  |
| P3  | `#909399` | info    | 灰色，低优先级  |

变量：`--color-priority-p0` ~ `--color-priority-p3`。

### 4.3 缺陷等级色

| 等级  | 色值        | 对应功能色  | 说明               |
| --- | --------- | ------ | ---------------- |
| 致命  | `#F56C6C` | danger | 红色               |
| 严重  | `#E6A23C` | warning | 橙色               |
| 一般  | `#909399` | info   | 信息灰（原黄色档废除，按确认改为信息灰） |
| 轻微  | `#67C23A` | success | 绿色（按确认：轻微 = 绿）    |

---

## 5. 脑图节点色

用于脑图中不同节点类型的视觉区分，以圆角色块徽标渲染在节点文本左侧（与 `badges.ts` 实现及详细设计 4.1 一致）。

| 节点类型       | 色值        | 样式                                   |
| ---------- | --------- | ------------------------------------ |
| 普通节点       | `#606266` | 深灰文字，无类型徽标                           |
| 测试用例       | `#A464FF` | 紫色徽标（自定义色，与优先级蓝互斥区分，不纳入 EP 色板）          |
| AI 生成用例节点   | `#00A6A6` | 青色「AI」文字徽标（自定义色，与类型 / 优先级色区分，不纳入 EP 色板），紧随紫色「用例」徽标右侧 |
| 前置条件       | `#409EFF` | 蓝色徽标                                 |
| 执行步骤       | `#67C23A` | 绿色徽标                                 |
| 预期结果       | `#E6A23C` | 橙色徽标                                 |
| 用例节点（P0）   | `#F56C6C` | 红色优先级徽标                              |
| 用例节点（P1）   | `#E6A23C` | 橙色优先级徽标                              |
| 用例节点（P2）   | `#409EFF` | 蓝色优先级徽标                              |
| 用例节点（P3）   | `#909399` | 灰色优先级徽标                              |

AI 标识仅用于 `type=case` 且 `aiGenerated=true` 的节点：人工用例与其他类型节点不显示「AI」徽标，徽标不提供点击交互。

推荐序号徽标（计划节点左侧 `#序号`）统一使用亮橙 `#FF6F00`：自定义色，与预期 / 执行橙区分，不纳入 EP 色板（同紫 `#A464FF` 先例）。

---

## 6. 导航与壳层结构

### 6.1 壳层形态（浅色 + 悬浮卡片）

- **顶栏**：白底、全宽固定，高 52px，底部 `Neutral-200` 描边；承载 logo、面包屑、动态菜单、用户区。
- **侧栏**：**悬浮卡片**，`top/left/bottom` 各留 16px（顶边与内容卡对齐，与内容卡间距 16px），宽 180px；白底、`Neutral-200` 描边、12px 圆角、`--shadow-float` 浮影。
- **内容区（方案 B）**：主体整体为**一张悬浮白卡**，四周 16px 页边距，内边距 16px，与侧栏卡同描边、同圆角、同浮影，形成对称双卡。
- **客户端形态差异**：Web 版（浏览器）保持内容区四周 16px 页边距；桌面版页面主体左右页边距归零，贴视口的外缘同步移除圆角与浮影（管理端侧栏左缘、内容卡右缘，双栏页模块侧栏左缘与主内容卡右缘），上下页边距、内容卡内边距及卡间距仍为 16px。
- **页面底**：`Neutral-50`（`#F5F7FA`），透过卡片四周留白可见，构成「灰底浮白卡」的层次。
- 双栏页（功能测试 / 接口测试 / 需求 / 计划 / 评审等）：内容容器透明让位，拆分为「模块侧栏卡 + 主内容卡」并排，两张等高悬浮卡片同规格。

```
┌──────────────────────────────────────────────────┐
│ 顶栏（白底 · 52px · 全宽固定 · 底部描边）              │
├───────────────────────────────────────────────────┤
│ 页面底 #F5F7FA（顶栏下留 16px，两卡顶边对齐）             │
│  ┌──────┐  ┌────────────────────────────────────┐  │
│  │ 侧栏  │  │ 内容区（悬浮白卡 · Web 版四周 16px 页边距）│  │
│  │ 悬浮  │  │  ┌──────────────────────────────┐  │  │
│  │ 卡片  │  │  │ 页头 + 卡片（内边距 16px）        │  │  │
│  │ 180px│  │  └──────────────────────────────┘  │  │
│  └──────┘  └────────────────────────────────────┘  │
└───────────────────────────────────────────────────┘
   两卡均为白底 12px 圆角 + 浮影；顶边同在顶栏下 16px
```

### 6.2 导航元素色

| 元素          | 色值        | 变量                   | 说明          |
| ----------- | --------- | -------------------- | ----------- |
| 顶栏 / 侧栏背景   | `#FFFFFF` | `--shell-bg`         | 白底          |
| 顶栏 / 卡片描边   | `#E4E7ED` | `--shell-border`     | 1px 描边      |
| 导航 / 菜单文字   | `#606266` | `--shell-text`       | 常规项         |
| 强文字（logo 等） | `#303133` | `--shell-text-strong`| 强调          |
| 菜单 hover 底 | `#F5F7FA` | `--shell-item-hover` | 浅灰          |
| 菜单选中底      | `#ECF5FF` | `--shell-item-active`| 浅蓝底 + `#409EFF` 文字 |
| 动态菜单选中     | `#409EFF` | `--color-primary-500` | 蓝色文字 + 底部指示条 |
| 页面底        | `#F5F7FA` | `--color-neutral-50`  | 灰底          |

### 6.3 模式区分（结构而非色相）

三模式导航元素色值完全一致（见 6.2），差异由结构表达：

- **管理模式**：固定悬浮模块侧栏（用户、空间、角色等）+ 内容卡。
- **空间模式**：顶栏动态菜单，无侧栏，内容区为整幅悬浮白卡。
- **项目模式**：顶栏动态菜单 + 双栏页时的模块侧栏卡（需求 / 用例 / 计划 / 评审 / 接口调试等）。

---

## 7. CSS 变量定义

```css
:root {
  /* 主色（Element Plus primary）：仅按钮 / 链接 / 选中，不表达状态 */
  --color-primary-50: #ecf5ff;   /* light-9 · 选中浅底 */
  --color-primary-100: #c6e2ff;  /* light-7 */
  --color-primary-200: #a0cfff;  /* light-5 */
  --color-primary-300: #8cc5ff;  /* light-4 */
  --color-primary-400: #79bbff;  /* light-3 */
  --color-primary-500: #409eff;  /* base */
  --color-primary-600: #337ecc;  /* dark-2 · 悬停 */
  --color-primary-700: #337ecc;  /* dark-2 · 按下（EP 最深阶，同值复用） */

  /* 中性色（EP text / border / fill） */
  --color-neutral-0: #ffffff;
  --color-neutral-25: #fafafa;
  --color-neutral-50: #f5f7fa;
  --color-neutral-100: #f0f2f5;
  --color-neutral-200: #e4e7ed;
  --color-neutral-300: #dcdfe6;
  --color-neutral-400: #a8abb2;
  --color-neutral-500: #909399;
  --color-neutral-600: #606266;
  --color-neutral-700: #606266;
  --color-neutral-800: #303133;
  --color-neutral-900: #303133;

  /* 状态色（EP 四功能色 + danger dark-2 阻塞档） */
  --color-success: #67c23a;
  --color-success-strong: #529b2e;
  --color-success-light: #f0f9eb;
  --color-success-border: #c2e7b0;
  --color-warning: #e6a23c;
  --color-warning-strong: #b88230;
  --color-warning-light: #fdf6ec;
  --color-warning-border: #f5dab1;
  --color-danger: #f56c6c;
  --color-danger-strong: #c45656;
  --color-danger-light: #fef0f0;
  --color-danger-border: #fbc4c4;
  --color-info: #909399;          /* 未执行 / 缺陷「一般」 */
  --color-info-light: #f4f4f5;
  --color-blocked: #c45656;        /* 阻塞 = danger dark-2 */
  --color-blocked-light: #f9eeee;
  --color-blocked-border: #e7bbbb;

  /* 优先级色 */
  --color-priority-p0: #f56c6c;
  --color-priority-p1: #e6a23c;
  --color-priority-p2: #409eff;
  --color-priority-p3: #909399;

  /* 缺陷等级色 */
  --color-bug-fatal: #f56c6c;
  --color-bug-serious: #e6a23c;
  --color-bug-general: #909399;
  --color-bug-minor: #67c23a;

  /* 脑图节点色 */
  --color-node-normal: #606266;
  --color-node-case: #a464ff;      /* 自定义紫，与优先级色标区分 */
  --color-node-precondition: #409eff;
  --color-node-step: #67c23a;
  --color-node-expected: #e6a23c;

  /* 壳层（浅色白底顶栏 + 悬浮卡片侧栏） */
  --shell-bg: #ffffff;
  --shell-border: #e4e7ed;
  --shell-text: #606266;
  --shell-text-strong: #303133;
  --shell-item-hover: #f5f7fa;
  --shell-item-active: #ecf5ff;

  /* 页面布局（悬浮壳层尺寸） */
  --header-height: 52px;
  --sidebar-width: 180px;
  --sidebar-collapsed-width: 48px;
  --float-gap: 16px;    /* 悬浮卡与视口 / 相邻卡的留白 */
  --page-pad: 16px;      /* 内容白卡内边距 */
  --card-pad: 24px;      /* 卡片内边距 */
  --block-gap: 24px;     /* 区块间距 */

  /* 字号（与 Element Plus 基准对齐） */
  --font-size-2xs: 10px;
  --font-size-xs: 12px;
  --font-size-sm: 13px;
  --font-size-base: 14px;
  --font-size-lg: 16px;
  --font-size-xl: 18px;
  --font-size-2xl: 20px;
  --font-size-3xl: 24px;

  /* 字体：系统无衬线字体栈，不引外部字体 */
  --font-family:
    -apple-system, BlinkMacSystemFont, 'Segoe UI', 'PingFang SC', 'Hiragino Sans GB', 'Microsoft YaHei',
    'Helvetica Neue', Arial, sans-serif;
  --font-mono: 'SFMono-Regular', Consolas, 'Liberation Mono', Menlo, Courier, monospace;

  /* 间距 */
  --space-xs: 4px;
  --space-sm: 8px;
  --space-md: 12px;
  --space-lg: 16px;
  --space-xl: 24px;
  --space-2xl: 32px;

  /* 圆角 */
  --radius-sm: 4px;
  --radius-md: 6px;
  --radius-lg: 8px;
  --radius-xl: 12px;

  /* 阴影（收敛、低对比） */
  --shadow-sm: 0 1px 2px 0 rgba(0, 0, 0, 0.04);
  --shadow-md: 0 4px 12px -2px rgba(0, 0, 0, 0.06);
  --shadow-lg: 0 12px 32px -8px rgba(0, 0, 0, 0.12);
  --shadow-card: 0 1px 2px rgba(0, 0, 0, 0.04);
  --shadow-card-hover: 0 6px 16px -4px rgba(0, 0, 0, 0.08);
  --shadow-float: 0 6px 20px -6px rgba(0, 0, 0, 0.08); /* 悬浮卡片侧栏 / 内容卡 */

  /* 过渡 */
  --transition-fast: 0.15s ease;
  --transition-base: 0.2s ease;
}
```

> **与项目原型的对应关系**：`prototype/assets/tokens.css` 采用同值短名（`--n-*` ↔ `--color-neutral-*`、`--brand-*` ↔ `--color-primary-*`、`--st-*` / `--priority-*` / `--bug-*` ↔ 各状态变量），移植到 `web/src` 时以本节变量名为准。

> **客户端形态与布局变量**：客户端形态仅改变页面主体左右外边距与贴视口外缘的圆角/浮影——Web 版取 `--float-gap` 并保留完整悬浮卡外观，桌面版左右外边距取 0、外缘圆角与浮影移除；上下页边距与 `--page-pad` 不随形态变化。

---

## 8. 应用示例

### 8.1 按钮（主 / 次 / 文字 / 危险四型，结构对齐 Element Plus）

| 类型   | 背景色        | 文字色        | 边框色        | 悬停色                     |
| ---- | ---------- | ---------- | ---------- | ----------------------- |
| 主要按钮 | `#409EFF`  | `#FFFFFF`  | 无          | `#337ECC`               |
| 次要按钮 | `#FFFFFF`  | `#606266`  | `#DCDFE6`  | 底 `#F5F7FA` / 边 `#A8ABB2` / 字 `#303133` |
| 文字按钮 | 透明          | `#606266`  | 无          | 底 `#F0F2F5` / 字 `#303133`  |
| 危险按钮 | `#F56C6C`  | `#FFFFFF`  | 无          | `#C45656`               |

规格：高 32px、圆角 6px；禁用态 `opacity: 0.45`。不单独设置「成功按钮」——绿色仅作状态色使用。

### 8.2 标签与状态徽标

| 形态       | 背景色                | 文字色               | 说明                    |
| -------- | ------------------ | ----------------- | --------------------- |
| 状态徽标（圆点+文案） | 透明                  | `#606266`         | 7px 彩色圆点表状态（见 4.1），文案区分语义 |
| 语义 Tag   | 对应语义浅底（如 `#F0F9EB`） | 对应语义色 / 强调档        | 6px 圆点取 `currentColor`  |
| 描边 Tag   | 透明                  | `#606266`         | 边框 `#DCDFE6`，用于中性分类标签  |

### 8.3 表格

| 元素    | 色值         |
| ----- | ---------- |
| 表头背景  | `#F5F7FA`  |
| 表格行悬停 | `#FAFAFA`  |
| 斑马纹行  | `#F0F2F5`  |
| 边框    | `#E4E7ED`  |

---

### 8.4 列表工作区与卡片反馈

- 筛选区、表格与分页使用连续工作区布局，内部优先以间距、标题和分割线表达关系；避免同层级重复卡片边框与阴影。
- 静态卡片悬停时保持原有阴影。只有具备明确点击或导航行为的卡片可使用 `--shadow-card-hover`，并提供等价键盘操作与焦点反馈；静态卡片内含按钮不代表整张卡片可交互。
- 页面标题使用 `--font-size-2xl`，区域标题使用 `--font-size-lg`，正文及表格核心字段使用 `--font-size-base`；时间与辅助说明使用 `--font-size-xs` 或 `--font-size-sm`，必须保持可读对比度。
- 工具栏按快捷过滤、检索条件和页面操作分组，搜索框可伸缩，空间不足时换行。主要操作位于操作组右侧，控件优先使用 Element Plus 默认配置和公开 CSS 变量。
- 具体字段、空态动作、错误恢复及滚动边界由各模块交互设计定义；样板页以缺陷管理交互设计第 1.1.2 节为准。

## 修改记录

| 版本 | 日期 | 说明 |
| ---- | ---- | ---- |
| V1.0 | 2026-09-23 | 初始版本，后续历史修订由 Git 记录承载 |
| V1.0 | 2026-11-15 | 明确列表连续工作区、静态与交互卡片反馈、文字层级及工具栏响应式基线 |
| V1.0 | 2026-11-20 | 脑图节点色补充 AI 生成用例节点的青色「AI」徽标及其显示范围 |
| V1.0 | 2026-11-24 | 项目原型目录由 `web/demos` 迁移为根目录 `prototype/`，并同步引用 |
| V1.0 | 2026-12-04 | 6.1 壳层形态补充客户端形态差异：桌面版页面主体左右页边距归零并移除贴视口外缘圆角/浮影，Web 版保持 16px；同步布局变量说明 |
