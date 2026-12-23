// 仅访问本地回环固定页做普通 UI 验证；不提供任意目标导航或脚本执行入口。
import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { after, before, describe, it } from 'node:test';
import { chromium, type Browser } from 'playwright';
import { buildObservation, type DomSnapshot } from '../../src/observe/observation.js';
import { BrowserActionExecutor } from '../../src/browser/executor.js';
import type { ResolvedSessionStart } from '../../src/protocol/frames.js';
import { startFixtureServer, type FixtureServer } from '../helpers/fixture-server.js';

const browserExecutable = chromium.executablePath();

describe('本地固定契约页浏览器用例', () => {
  let fixture: FixtureServer | undefined;
  let browser: Browser | undefined;

  before(async () => {
    // 浏览器缺失即验证未完成，显式失败，不用跳过冒充通过。
    if (!existsSync(browserExecutable)) {
      throw new Error(`Chromium 未安装：先执行 pnpm exec playwright install chromium（期望路径 ${browserExecutable}）`);
    }
    fixture = await startFixtureServer();
    browser = await chromium.launch({ headless: true });
  });

  after(async () => {
    await browser?.close();
    await fixture?.close();
  });

  it('只打开固定页：观察结构满足契约且不含密码值', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');

    const context = await browser.newContext({ baseURL: fixture.origin });
    const page = await context.newPage();
    await page.goto(fixture.url);

    // 固定快照函数只读取本地固定页的可访问属性，不执行被测页面提供的脚本。
    const snapshot = await page.evaluate((): DomSnapshot => ({
      frameId: 'main',
      url: location.href,
      title: document.title,
      pageType: 'form',
      toasts: [],
      dialogs: [],
      tabs: [{ handle: 't1', url: location.href, title: document.title, active: true }],
      elements: Array.from(document.querySelectorAll('[data-testid]')).map((node) => {
        const element = node as HTMLElement;
        return {
          depth: 0,
          text: element.textContent ?? '',
          role: element.getAttribute('role') ?? element.tagName.toLowerCase(),
          name: element.getAttribute('data-testid') ?? undefined,
          placeholder: element.getAttribute('placeholder') ?? undefined,
          interactable: !element.hasAttribute('disabled'),
          inputType: element.getAttribute('type') ?? undefined,
        };
      }),
    }));

    const observation = buildObservation(snapshot);
    assert.equal(observation.url, fixture.url);
    assert.equal(observation.elements[0]?.ref, 'e1');
    assert.ok(observation.elements.some((element) => element.name === 'login-submit'));
    assert.equal(JSON.stringify(observation).includes('fixture-secret-value'), false);
    assert.equal(await page.locator('[data-testid="status"]').textContent(), '初始状态');
    await context.close();
  });

  it('固定页普通 UI 交互可观察', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');

    const context = await browser.newContext({ baseURL: fixture.origin });
    const page = await context.newPage();
    await page.goto(fixture.url);

    await page.locator('[data-testid="username"]').fill('alice');
    await page.locator('[data-testid="password"]').fill('fixture-secret-value');
    await page.locator('[data-testid="login-submit"]').click();

    await assert.doesNotReject(async () => {
      await page.waitForFunction(() => document.querySelector('[data-testid="status"]')?.textContent === '已提交');
    });
    assert.equal(await page.locator('[data-testid="status"]').textContent(), '已提交');
    // 密码框仍保留值，但观察裁剪不得把密码值带入回传结构。
    const passwordValue = await page.locator('[data-testid="password"]').inputValue();
    assert.equal(passwordValue, 'fixture-secret-value');
    await context.close();
  });

  it('真实浏览器执行面按 ref 执行、观察脱敏并产出可上传 PNG', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    const config: ResolvedSessionStart = {
      sessionId: 'b1f7ddbe-fef6-4b8a-a8b4-725ec2fc53c1',
      taskId: '0f5e4c8b-3a2d-4c9e-9b4f-9d2c30b3b0d1',
      uploadCredential: 'opaque-upload-credential',
      uploadCredentialExpiresAt: '2099-01-01T00:00:00.000Z',
      leaseTtlSec: 120,
      caseCount: 1,
      execParams: { actionTimeout: 10_000, allowEvaluate: true, readOnly: false },
      budgetSeq: 0,
    };
    const executor = fastExecutor(browser);
    await executor.begin(config);
    try {
      const navigated = await executor.execute('navigate', { url: fixture.url }, config);
      assert.equal(navigated.ok, true);

      const captured = await executor.observe('manual', config);
      assert.equal(captured.observation.elements.some((element) => element.name === 'login-submit'), true);
      assert.equal(JSON.stringify(captured.observation).includes('fixture-secret-value'), false);

      const filled = await executor.execute('fill', {
        refHint: { selector: '[data-testid="username"]' },
        value: 'alice',
      }, config);
      assert.equal(filled.ok, true);

      const clicked = await executor.execute('click', {
        refHint: { selector: '[data-testid="login-submit"]' },
      }, config);
      assert.equal(clicked.ok, true);

      const found = await executor.execute('find_text', { value: '已提交' }, config);
      assert.equal(found.ok, true);

      const evaluated = await executor.execute('evaluate', { source: 'document.title' }, config);
      assert.equal(evaluated.observation.semantic.evaluateResult, 'RoboTest Runner 固定契约页');

      const shot = await executor.execute('screenshot', {}, config);
      assert.equal(shot.ok, true);
      assert.equal(shot.screenshot?.[0], 0x89);
    } finally {
      await executor.end();
    }
  });

  it('定位即等待：导航后晚出现的元素仍可命中', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    const config = browserConfig(3_000);
    const executor = fastExecutor(browser);
    await executor.begin(config);
    try {
      const navigated = await executor.execute('navigate', { url: fixture.url }, config);
      assert.equal(navigated.ok, true);

      // 模拟 Vue 这类渲染晚于 domcontentloaded 的页面：定位发起后元素才挂载
      const filling = executor.execute('fill', {
        refHint: { placeholder: '晚到的输入框' },
        value: 'alice',
      }, config);
      await delay(200);
      const page = browser.contexts().at(-1)?.pages()[0];
      assert.ok(page !== undefined);
      await page.evaluate(() => {
        const input = document.createElement('input');
        input.id = 'late-input';
        input.placeholder = '晚到的输入框';
        document.body.append(input);
      });

      const filled = await filling;
      assert.equal(filled.ok, true);
      assert.equal(await page.inputValue('#late-input'), 'alice');
    } finally {
      await executor.end();
    }
  });

  it('定位等待窗口耗尽仍零命中时回 not_found', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    const config = browserConfig(400);
    const executor = fastExecutor(browser);
    await executor.begin(config);
    try {
      const navigated = await executor.execute('navigate', { url: fixture.url }, config);
      assert.equal(navigated.ok, true);

      const started = Date.now();
      const filled = await executor.execute('fill', {
        refHint: { placeholder: '不存在的输入框' },
        value: 'alice',
      }, config);
      assert.equal(filled.ok, false);
      assert.equal(filled.reasonCode, 'not_found');
      assert.ok(Date.now() - started >= 400, '应等满 actionTimeout 才判 not_found');
    } finally {
      await executor.end();
    }
  });

  it('press 缺省作用于当前焦点', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    const config = browserConfig(3_000);
    const executor = fastExecutor(browser);
    await executor.begin(config);
    try {
      const navigated = await executor.execute('navigate', { url: fixture.url }, config);
      assert.equal(navigated.ok, true);
      const filled = await executor.execute('fill', {
        refHint: { selector: '[data-testid="username"]' },
        value: 'alice',
      }, config);
      assert.equal(filled.ok, true);

      const pressed = await executor.execute('press', { key: 'Tab' }, config);
      assert.equal(pressed.ok, true);

      const page = browser.contexts().at(-1)?.pages()[0];
      assert.ok(page !== undefined);
      assert.equal(await page.evaluate(() => document.activeElement?.id), 'password');
    } finally {
      await executor.end();
    }
  });

  it('find_text 接受 anchor 并等待文本出现', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    const config = browserConfig(3_000);
    const executor = fastExecutor(browser);
    await executor.begin(config);
    try {
      const navigated = await executor.execute('navigate', { url: fixture.url }, config);
      assert.equal(navigated.ok, true);

      // 模型按提示词参数清单用 anchor 承载待确认文本；文本晚于动作出现时应等到而不是直接 not_found
      const finding = executor.execute('find_text', { anchor: '晚到的提示' }, config);
      await delay(200);
      const page = browser.contexts().at(-1)?.pages()[0];
      assert.ok(page !== undefined);
      await page.evaluate(() => {
        const tip = document.createElement('div');
        tip.textContent = '晚到的提示';
        document.body.append(tip);
      });

      const found = await finding;
      assert.equal(found.ok, true);
    } finally {
      await executor.end();
    }
  });

  it('语义摘要只取可见弹窗：关闭后残留在 DOM 的弹窗不再上报', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    const config = browserConfig(1_000);
    const executor = fastExecutor(browser);
    await executor.begin(config);
    try {
      const navigated = await executor.execute('navigate', { url: fixture.url }, config);
      assert.equal(navigated.ok, true);
      const page = browser.contexts().at(-1)?.pages()[0];
      assert.ok(page !== undefined);

      // Element Plus 关闭对话框后节点仍在 DOM（display:none）；上报它会让模型反复点已消失的「确定」
      await page.evaluate(() => {
        const closed = document.createElement('div');
        closed.setAttribute('role', 'dialog');
        closed.style.display = 'none';
        closed.textContent = '已关闭的弹窗 取消 确定';
        document.body.append(closed);
      });
      const closedShot = await executor.observe('manual', config);
      assert.equal(closedShot.observation.semantic.dialogs.some((text) => text.includes('已关闭的弹窗')), false);

      await page.evaluate(() => {
        const open = document.createElement('div');
        open.setAttribute('role', 'dialog');
        open.textContent = '仍然打开的弹窗 取消 确定';
        document.body.append(open);
      });
      const openShot = await executor.observe('manual', config);
      assert.equal(openShot.observation.semantic.dialogs.some((text) => text.includes('仍然打开的弹窗')), true);
    } finally {
      await executor.end();
    }
  });

  it('文本定位忽略隐藏残留按钮：回 not_found 而不是点击超时', async () => {    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    const config = browserConfig(400);
    const executor = fastExecutor(browser);
    await executor.begin(config);
    try {
      const navigated = await executor.execute('navigate', { url: fixture.url }, config);
      assert.equal(navigated.ok, true);
      const page = browser.contexts().at(-1)?.pages()[0];
      assert.ok(page !== undefined);
      await page.evaluate(() => {
        const hidden = document.createElement('button');
        hidden.textContent = '确定';
        hidden.style.display = 'none';
        document.body.append(hidden);
      });

      const started = Date.now();
      const clicked = await executor.execute('click', { refHint: { text: '确定' } }, config);
      assert.equal(clicked.ok, false);
      assert.equal(clicked.reasonCode, 'not_found');
      assert.ok(Date.now() - started < 3_000, '隐藏命中应在定位窗口内判 not_found，不进入点击可见性等待');
    } finally {
      await executor.end();
    }
  });

  it('元素文本只取自身文本节点，不带子孙聚合', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    const config = browserConfig(1_000);
    const executor = fastExecutor(browser);
    await executor.begin(config);
    try {
      const navigated = await executor.execute('navigate', { url: fixture.url }, config);
      assert.equal(navigated.ok, true);
      const page = browser.contexts().at(-1)?.pages()[0];
      assert.ok(page !== undefined);
      await page.evaluate(() => {
        const wrap = document.createElement('div');
        wrap.setAttribute('data-testid', 'wrap');
        const child = document.createElement('span');
        child.setAttribute('data-testid', 'wrap-child');
        child.textContent = '子文本';
        wrap.append(child);
        document.body.append(wrap);
      });

      const captured = await executor.observe('manual', config);
      const wrap = captured.observation.elements.find((element) => element.name === 'wrap');
      assert.ok(wrap !== undefined);
      // 容器若带整页聚合文本，模型会从文本块里看到已消失的按钮文本并反复点击
      assert.equal((wrap.text ?? '').includes('子文本'), false);
      assert.equal(captured.observation.elements.some((element) => element.name === 'wrap-child' && element.text === '子文本'), true);
    } finally {
      await executor.end();
    }
  });

  it('动作回执等界面稳定：异步关闭的弹窗不会以「仍打开」回传', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    const config = browserConfig(3_000);
    const executor = fastExecutor(browser);
    await executor.begin(config);
    try {
      const navigated = await executor.execute('navigate', { url: fixture.url }, config);
      assert.equal(navigated.ok, true);

      // 模拟真实登录/新建：点确定后先发请求，回执到了才卸载弹窗
      const page = browser.contexts().at(-1)?.pages()[0];
      assert.ok(page !== undefined);
      await page.evaluate(() => {
        const dialog = document.createElement('div');
        dialog.setAttribute('role', 'dialog');
        const label = document.createElement('span');
        label.textContent = '新建工作空间';
        const confirm = document.createElement('button');
        confirm.setAttribute('data-testid', 'dialog-confirm');
        confirm.textContent = '确定';
        confirm.addEventListener('click', () => {
          setTimeout(() => dialog.remove(), 450);
        });
        dialog.append(label, confirm);
        document.body.append(dialog);
      });

      const clicked = await executor.execute('click', {
        refHint: { selector: '[data-testid="dialog-confirm"]' },
      }, config);

      assert.equal(clicked.ok, true);
      // 等稳前这里会回 1 个弹窗，模型据此原样再点一次确定（第二次必 not_found）
      assert.deepEqual(clicked.observation.semantic.dialogs, []);
      assert.equal(clicked.observation.elements.some((element) => element.name === 'dialog-confirm'), false);
    } finally {
      await executor.end();
    }
  });

  it('动作原语执行前先按操作节奏等待，再触碰页面', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    const config = browserConfig(3_000);
    const executor = new BrowserActionExecutor(browser, { actionDelayMs: () => 800 });
    await executor.begin(config);
    try {
      const navigated = await executor.execute('navigate', { url: fixture.url }, config);
      assert.equal(navigated.ok, true);
      const page = browser.contexts().at(-1)?.pages()[0];
      assert.ok(page !== undefined);
      await page.evaluate(() => {
        const marker = globalThis as typeof globalThis & { __clickedAt?: number };
        marker.__clickedAt = 0;
        document.querySelector('[data-testid="login-submit"]')
          ?.addEventListener('click', () => { marker.__clickedAt = Date.now(); });
      });

      const started = Date.now();
      const clicked = await executor.execute('click', {
        refHint: { selector: '[data-testid="login-submit"]' },
      }, config);
      assert.equal(clicked.ok, true);

      const clickedAt = await page.evaluate(() =>
        (globalThis as typeof globalThis & { __clickedAt?: number }).__clickedAt ?? 0);
      // 点击早于节奏时长即说明等待排在了交互之后或根本没生效
      assert.ok(clickedAt - started >= 800, `点击早于节奏等待：${String(clickedAt - started)}ms`);
    } finally {
      await executor.end();
    }
  });
});

/** 语义用例不关心真实节奏耗时，注入 0 免得每步多等 0.5–1s。 */
function fastExecutor(browser: Browser): BrowserActionExecutor {
  return new BrowserActionExecutor(browser, { actionDelayMs: () => 0 });
}

function browserConfig(actionTimeout: number): ResolvedSessionStart {
  return {
    sessionId: 'b1f7ddbe-fef6-4b8a-a8b4-725ec2fc53c1',
    taskId: '0f5e4c8b-3a2d-4c9e-9b4f-9d2c30b3b0d1',
    uploadCredential: 'opaque-upload-credential',
      uploadCredentialExpiresAt: '2099-01-01T00:00:00.000Z',
    leaseTtlSec: 120,
    caseCount: 1,
    execParams: { actionTimeout, allowEvaluate: false, readOnly: false },
    budgetSeq: 0,
  };
}

function delay(ms: number): Promise<void> {
  return new Promise((resolve) => {
    setTimeout(resolve, ms);
  });
}
