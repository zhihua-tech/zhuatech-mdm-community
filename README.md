# 知华主数据管理平台 · 社区源码版

[简体中文](README.md) · [English](README.en.md)

围绕组织、物料、客户、供应商和地点等数据域，配置模型、校验记录、发起审批，并追溯生效版本。这里的 MDM 指 Master Data Management，不是移动设备管理。

由 [知华科技（上海如静知华信息科技有限公司）](https://www.zhuatech.cn/) 提供。关键功能：企业主数据模型、数据质量与发布治理。

## 主数据跨系统编码查重

在工作台打开「主数据跨系统编码查重」或访问部署后的 `/handover.html`。核查跨来源数据的主键与名称。按数据域隔离；编码经全半角及大小写归一，名称合并连续空白，不按相似度自动合并。 先点击“载入示例”再“执行核对”，可复制输入格式，或导入最多 1 MiB、500 行的 UTF-8 JSON 数组。字段顺序不限：来源行号、数据域、来源系统、业务编码、标准名称。可筛选异常并导出 CSV。

**来源映射核查清单：** 按数据域列出涉及行、来源系统、编码和名称，分别识别同码异名、同名异码及重复来源。按编号及当前筛选导出本期数据，缺失记录不参与复算。任一端匹配即列出关联对，同一对仅一条。单次超过 10,000 对时拒绝导出，请缩小筛选范围。

**整改后复核：** 首次核对后点击「设为基线」，更新输入或导入同一范围的新批次，再执行核对。按来源行号匹配，区分转为异常、持续异常、已恢复、新增及本期缺失。两期均无异常时也会标明调整。缺失不代表已解决，需单独核实。可按编号、变化和本期异常联合筛选，CSV 仅导出筛选结果。基线只在当前页内存保留，移除基线可保留本期输入；清空两期或离开页面即清除。

本地浏览器只读工具，不自动读取后台数据、不回写、不代替审批。请使用经授权的脱敏数据；关闭前妥善保存报告。测试：`node --test test/handover.test.mjs`。

## 业务流程

配置模型 → 预检导入或建立草稿 → 提交修订与独立审批 → 发布 → 查询历史或质量问题。

接入 API 与变更订阅按配置和角色授权启用，基础人工治理可独立使用。此仓库与既有 `zhuatech-mdm` 独立。

![客户数据域模型（示例字段）](docs/images/11-model.png)

## 本地运行

需要 Java 21、Maven 3.9+、Node.js 22.12+（建议 Node 24）。在项目根目录执行：

```bash
npm --prefix frontend ci
npm --prefix frontend run build
mvn -f backend/pom.xml clean package
node scripts/start-local.mjs
```

访问 [本机页面](http://127.0.0.1:18972/)。首次在空本地库启动会创建 `admin`，随机初始密码见 `var/local-admin.json`；不向仓库提交凭据。修改密码后以新密码为准。前端为 React、JavaScript、Vite 与 Fusion Next，后端为 Java 21／Spring Boot／Spring JDBC，Flyway 管理迁移。本地使用 H2，MySQL 8.4 作为关系数据库选项。

- [接口说明](docs/API.md) · [配置变量示例](.env.example)
- [变更订阅 Python 示例](examples/consume_once.py)

## 使用许可与联系

按 [知华科技社区源码许可](LICENSE) 公开源码，仅可用于**个人非商业学习、研究与技术交流**；商用须事先取得**书面授权**。这不是 OSI 认可的开源许可证。第三方依赖按各自许可证使用，见 [NOTICE](NOTICE)。

如需商业授权、深度定制、私有化部署、系统集成或软件实施，请访问 [知华科技官网](https://www.zhuatech.cn/)；也可以任选一个二维码扫码，微信号 **zhuatech** 或 **zhuatech2**。

<p>
  <img src="docs/images/zhuatech-wechat-consulting.png" width="220" alt="知华科技微信咨询二维码一" />
  <img src="docs/images/zhuatech-wechat-consulting-2.png" width="220" alt="知华科技微信咨询二维码二" />
</p>

Copyright © 2026 上海如静知华信息科技有限公司（知华科技）
