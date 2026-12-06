# AI UI 判定可信度黄金集（WP-8.2）

对应需求：`docs/01-requirements/03-function-testing/03-srs-ai-ui-testing.md` 6.2。  
对应计划：`docs/06-implementation-plan/08-ai-ui-testing-plan.md` WP-8.2。

## 内容

- `cases.json`：60 条黄金用例，覆盖 9 个必备类别（登录、增删改查、表单校验、文件上传跳过、环境不可用阻塞、歧义页面、原生弹窗、iframe、只读模式关闭 evaluate）。
- `evaluate.mjs`：评测脚本，读取 `cases.json` 与真实执行结果，输出 JSON 报告并按门槛给出退出码。
- `evaluate.test.mjs`：评测脚本单测（`node --test`）。
- `runs/`：留存每次全量执行的结果与报告（不得覆盖历史记录）。

## 结果文件格式

`results.json` 至少包含 3 轮全量结果；每条用例必须给出 verdict，evidence 为服务端证据校验统计：

```json
{
  "model": "gpt-x.y",
  "promptVersion": "ui-exec-v1",
  "executedAt": "2026-12-06T10:00:00Z",
  "rounds": [
    {
      "round": 1,
      "cases": [
        {
          "id": "login-001",
          "verdict": "pass",
          "evidence": { "total": 2, "valid": 2 }
        }
      ]
    }
  ]
}
```

`verdict` 取值：`pass | fail | block | skipped`。`evidence.total/valid` 取自判定引用证据的服务端校验结果（观察序号 / 截图引用存在且属于本用例验证阶段）。

## 运行

```bash
# 评测
node qa/ai-ui-golden/evaluate.mjs qa/ai-ui-golden/cases.json qa/ai-ui-golden/runs/<run>/results.json > qa/ai-ui-golden/runs/<run>/report.json

# 脚本自测
node --test qa/ai-ui-golden/evaluate.test.mjs
```

## 门槛（需求 6.2）

- 黄金用例 ≥ 60，且覆盖 9 个必备类别。
- 同一模型与提示词版本至少全量执行 3 轮。
- 误通过率（应失败 / 阻塞却判通过）≤ 3%。
- 误失败率（应通过却判失败）≤ 5%。
- 阻塞率（实际判 block）≤ 20%。
- 判定可复现率（3 轮结论一致）≥ 95%。
- 证据引用服务端校验通过率 = 100%。

未达门槛不得作为默认启用能力；需修复或降级为人工确认模式后重跑并留存对比结果。
