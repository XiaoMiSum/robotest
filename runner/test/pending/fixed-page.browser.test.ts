// 待接入：Playwright 依赖尚未过会批准，本用例不参与默认 build / typecheck / test。
// 用例意图保留：本地固定页观察结构满足详设 3.2.3，且密码值不进观察与轨迹。
// 过会批准并完成 WP-0.2 浏览器安装后，再启用本用例并补跑，不把跳过视作通过。
import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { after, before, describe, it } from 'node:test';
import { chromium, type Browser } from 'playwright';
import { isAllowedOrigin } from '../../src/guards/origin-whitelist.js';
import { buildObservation, type DomSnapshot } from '../../src/observe/observation.js';
import { startFixtureServer, type FixtureServer } from '../helpers/fixture-server.js';

const browserAvailable = existsSync(chromium.executablePath());

describe('本地固定契约页浏览器用例', () => {
  let fixture: FixtureServer | undefined;
  let browser: Browser | undefined;

  before(async () => {
    if (!browserAvailable) return;
    fixture = await startFixtureServer();
    browser = await chromium.launch({ headless: true });
  });

  after(async () => {
    await browser?.close();
    await fixture?.close();
  });

  it(
    '只打开固定页：观察结构满足契约且不含密码值',
    { skip: !browserAvailable && 'Playwright 依赖待过会批准，浏览器用例未接入' },
    async () => {
      if (fixture === undefined || browser === undefined) throw new Error('fixture 未就绪');
      assert.equal(isAllowedOrigin(fixture.url, [fixture.origin]), true);

      const context = await browser.newContext({ baseURL: fixture.origin });
      const page = await context.newPage();
      await page.goto(fixture.url);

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
    },
  );
});
