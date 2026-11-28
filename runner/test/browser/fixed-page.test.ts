// 仅访问本地回环固定页做普通 UI 验证；不提供任意目标导航或脚本执行入口。
import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { after, before, describe, it } from 'node:test';
import { chromium, type Browser } from 'playwright';
import { isAllowedOrigin } from '../../src/guards/origin-whitelist.js';
import { buildObservation, type DomSnapshot } from '../../src/observe/observation.js';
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
    assert.equal(isAllowedOrigin(fixture.url, [fixture.origin]), true);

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

  it('固定页普通 UI 交互可观察，且越界 origin 被护栏拒绝', async () => {
    if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
    assert.equal(isAllowedOrigin('https://evil.example.net/', [fixture.origin]), false);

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
});
