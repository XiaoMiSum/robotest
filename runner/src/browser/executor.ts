import type { Dialog, Frame, Locator, Page } from 'playwright';
import type { ActionParams, ActionRefHint, ExecutionAction } from '../protocol/action.js';
import type { ResolvedSessionStart } from '../protocol/frames.js';
import type { Observation } from '../protocol/observation.js';
import type { ReasonCode } from '../protocol/reason-code.js';
import { buildObservation, type DomSnapshot, type DomSnapshotElement } from '../observe/observation.js';
import type { ActionExecutor, ExecutionOutcome, ObservationCapture } from '../session/executor.js';
import { randomActionDelay, type ActionDelayMs } from './pacing.js';

const REF_ATTRIBUTE = 'data-robotest-ref';
const MAX_SCREENSHOT_BYTES = 300 * 1024;
const MAX_SCREENSHOT_DIMENSION = 1280;
const SELECTOR_PATTERN = /^\[(data-testid|name|id)="([^"]+)"\]$/;
/**
 * 动作回执的等稳口径：界面连续两次快照一致且安静期 500ms 才算「动作之后」的界面。
 * 500ms 覆盖同城接口回执 + 组件退场动画；预算 1500ms 兜住慢接口，耗尽按当时界面返回，不阻塞批次。
 */
const SETTLE_BUDGET_MS = 1500;
const SETTLE_INTERVAL_MS = 150;
const SETTLE_QUIET_MS = 500;

interface FrameSnapshot {
  frameId: string;
  url: string;
  title: string;
  pageType: string;
  toasts: string[];
  dialogs: string[];
  tabs: DomSnapshot['tabs'];
  elements: DomSnapshotElement[];
}

interface ExecutorOptions {
  proxy?: string;
  /** 节奏等待可注入：浏览器用例关心语义而非耗时，注入 0 免得每步真等 0.5–1s。 */
  actionDelayMs?: ActionDelayMs;
}

function errorReason(error: unknown): ReasonCode {
  if (!(error instanceof Error)) return 'no_response';
  const message = error.message.toLowerCase();
  if (message.includes('timeout') || message.includes('timed out')) return 'timeout';
  if (message.includes('strict mode') || message.includes('no element found')) return 'not_found';
  if (message.includes('evaluate')) return 'evaluate_error';
  return 'no_response';
}

function selectorOf(hint: ActionRefHint | undefined): string | null {
  if (hint?.selector === undefined) return null;
  return SELECTOR_PATTERN.test(hint.selector) ? hint.selector : null;
}

/** 真实浏览器执行面：只执行、只观察，不接触模型、预算与判定。 */
export class BrowserActionExecutor implements ActionExecutor {
  private context: import('playwright').BrowserContext | null = null;
  private page: Page | null = null;
  private readonly refFrames = new Map<string, Frame>();
  private readonly tabHandles = new Map<string, Page>();
  private dialog: Dialog | null = null;
  private revision = '';
  private actionTimeoutMs = 0;
  private readonly actionDelayMs: ActionDelayMs;

  constructor(
    private readonly browser: import('playwright').Browser,
    private readonly options: ExecutorOptions = {},
  ) {
    this.actionDelayMs = options.actionDelayMs ?? randomActionDelay;
  }

  async begin(config: ResolvedSessionStart): Promise<void> {
    await this.end();
    const context = await this.browser.newContext({
      ...(config.execParams.viewport === undefined ? {} : { viewport: config.execParams.viewport }),
      ...(this.options.proxy === undefined ? {} : { proxy: { server: this.options.proxy } }),
      // 下载一律拦截且不落盘，不依赖目标 origin 或导航拦截（详设 4.4）。
      acceptDownloads: false,
    });
    context.setDefaultTimeout(config.execParams.actionTimeout);
    this.actionTimeoutMs = config.execParams.actionTimeout;
    const page = await context.newPage();
    page.on('dialog', (dialog) => { this.dialog = dialog; });
    this.context = context;
    this.page = page;
    await this.capture();
  }

  async end(): Promise<void> {
    if (this.dialog !== null) {
      const pending = this.dialog;
      this.dialog = null;
      void pending.dismiss().catch(() => undefined);
    }
    this.refFrames.clear();
    this.tabHandles.clear();
    this.revision = '';
    this.page = null;
    const context = this.context;
    this.context = null;
    await context?.close().catch(() => undefined);
  }

  async execute(action: ExecutionAction, params: ActionParams, config: ResolvedSessionStart): Promise<ExecutionOutcome> {
    const page = this.page;
    if (page === null || this.context === null) return this.failure('no_response');
    try {
      // 详设 4.2 操作节奏：等待排在页面交互之前，等待期间界面同时在收敛；页面已关则按无响应失败，不把异常抛进帧处理。
      const delayMs = this.actionDelayMs();
      if (delayMs > 0) await page.waitForTimeout(delayMs);
    } catch {
      return this.failure('no_response');
    }
    const before = await this.capture();
    try {
      switch (action) {
        case 'navigate': {
          const url = params.url ?? '';
          await page.goto(url, { waitUntil: 'domcontentloaded' });
          return await this.success(before, true);
        }
        case 'back': {
          await page.goBack({ waitUntil: 'domcontentloaded' });
          return await this.success(before);
        }
        case 'switch_tab': {
          const target = this.tabHandles.get(params.handle ?? '');
          if (target === undefined) return this.failure('not_found', before);
          await target.bringToFront();
          this.page = target;
          return await this.success(before);
        }
        case 'close_tab': {
          const target = this.tabHandles.get(params.handle ?? '');
          if (target === undefined) return this.failure('not_found', before);
          await target.close();
          this.page = this.context.pages()[0] ?? null;
          if (this.page === null) return this.failure('no_response', before);
          return await this.success(before);
        }
        case 'click': {
          const target = await this.locate(params);
          if (target === null) return this.failure('not_found', before);
          await target.click();
          return await this.success(before);
        }
        case 'fill': {
          const target = await this.locate(params);
          if (target === null) return this.failure('not_found', before);
          await target.fill(params.value ?? '');
          return await this.success(before);
        }
        case 'press': {
          const key = params.key ?? '';
          // 无定位提示时作用于当前焦点：详设只要求按键，服务端预置与实际下发都不带 refHint（4.1、4.6）
          if (params.ref === undefined && params.refHint === undefined) {
            await page.keyboard.press(key);
            return await this.success(before);
          }
          const target = await this.locate(params);
          if (target === null) return this.failure('not_found', before);
          await target.press(key);
          return await this.success(before);
        }
        case 'select': {
          const target = await this.locate(params);
          if (target === null) return this.failure('not_found', before);
          await target.selectOption(params.value ?? '');
          return await this.success(before);
        }
        case 'hover': {
          const target = await this.locate(params);
          if (target === null) return this.failure('not_found', before);
          await target.hover();
          return await this.success(before);
        }
        case 'scroll': {
          const target = await this.locate(params);
          if (target !== null) {
            await target.scrollIntoViewIfNeeded();
          } else {
            const delta = params.direction === 'up' ? -600 : 600;
            await page.mouse.wheel(0, delta);
          }
          return await this.success(before);
        }
        case 'find_text': {
          // 模型按提示词里的参数清单可能用 anchor 承载待确认文本，与 value 等价处理
          const text = params.refHint?.text ?? params.value ?? params.anchor ?? '';
          if (text.length === 0 || !(await this.awaitAny(page, page.getByText(text, { exact: true })))) {
            return this.failure('not_found', before);
          }
          return await this.success(before);
        }
        case 'wait': {
          await page.waitForTimeout((params.seconds ?? 0) * 1000);
          return await this.success(before);
        }
        case 'screenshot': {
          const png = await this.capturePng(page);
          if (png === undefined) return this.failure('no_response', before);
          return await this.success(before, true, png);
        }
        case 'dialog': {
          const pending = this.dialog;
          if (pending === null) return this.failure('not_found', before);
          this.dialog = null;
          if (params.mode === 'dismiss') await pending.dismiss();
          else await pending.accept();
          return await this.success(before);
        }
        case 'evaluate': {
          const source = params.source ?? '';
          if (source.length === 0) return this.failure('evaluate_error', before);
          const result: unknown = await page.evaluate(source);
          await this.settle();
          const after = await this.capture({
            semantic: { evaluateResult: typeof result === 'string' ? result : JSON.stringify(result) },
          });
          return {
            ok: true,
            observation: after.observation,
            stale: after.revision !== before.revision,
          };
        }
        default:
          return this.failure('allowlist_violation', before);
      }
    } catch (error) {
      return this.failure(errorReason(error), before);
    }
  }

  async observe(reason: 'stale' | 'verify' | 'manual', _config: ResolvedSessionStart): Promise<ObservationCapture> {
    const page = this.page;
    if (page === null) throw new Error('runner session has no active page');
    // 取证与 stale 重观察同样要等界面稳定，否则会把尚未完成的上一动作的界面当成证据
    const captured = await this.settle();
    const screenshot = reason === 'verify' ? await this.capturePng(page) : undefined;
    return {
      observation: captured.observation,
      ...(screenshot === undefined ? {} : { screenshot }),
    };
  }

  private async locate(params: ActionParams): Promise<Locator | null> {
    const page = this.page;
    if (page === null) return null;
    if (params.ref !== undefined) {
      const frame = this.refFrames.get(params.ref);
      if (frame === undefined) return null;
      return await this.awaitSingle(page, frame.locator(`[${REF_ATTRIBUTE}="${params.ref}"]`));
    }
    const hint = params.refHint;
    if (hint?.text !== undefined && hint.text.length > 0) {
      return await this.awaitSingle(page, page.getByText(hint.text, { exact: true }));
    }
    if (hint?.placeholder !== undefined && hint.placeholder.length > 0) {
      return await this.awaitSingle(page, page.getByPlaceholder(hint.placeholder));
    }
    const selector = selectorOf(hint);
    if (selector !== null) {
      return await this.awaitSingle(page, page.locator(selector));
    }
    return null;
  }

  /**
   * 定位即等待：被测页面渲染晚于 domcontentloaded 是常态，立即 count() 会把刚打开的页面误判为 not_found。
   * 等待窗口取 actionTimeout，仍是「窗口耗尽即 not_found」，与详设 9-runner 4.2 的机械等待一致。
   * 只认可见命中（详设 4.6「可见文本精确匹配」）：已关闭弹窗的残留按钮命中后点击会一直等到超时，
   * 而 `not_found` 才是让服务端重观察的正确信号。
   */
  private async awaitSingle(page: Page, locator: Locator): Promise<Locator | null> {
    const visible = locator.filter({ visible: true });
    const deadline = Date.now() + this.actionTimeoutMs;
    for (;;) {
      if ((await visible.count()) === 1) return visible.first();
      if (Date.now() >= deadline) return null;
      await page.waitForTimeout(100);
    }
  }

  /** 文本确认同样走等待窗口：路由跳转或异步渲染后文本晚出现是常态。 */
  private async awaitAny(page: Page, locator: Locator): Promise<boolean> {
    const visible = locator.filter({ visible: true });
    const deadline = Date.now() + this.actionTimeoutMs;
    for (;;) {
      if ((await visible.count()) > 0) return true;
      if (Date.now() >= deadline) return false;
      await page.waitForTimeout(100);
    }
  }

  private async capture(overrides: { semantic?: Record<string, unknown> } = {}): Promise<{
    observation: Observation;
    revision: string;
  }> {
    const page = this.page;
    const context = this.context;
    if (page === null || context === null) throw new Error('runner session has no active page');
    const pages = context.pages();
    const titles = await Promise.all(pages.map(async (candidate) => candidate.title().catch(() => '')));
    const tabs = pages.map((candidate, index) => ({
      handle: `t${index + 1}`,
      url: candidate.url(),
      title: titles[index] ?? '',
      active: candidate === page,
    }));
    this.tabHandles.clear();
    for (const [index, candidate] of pages.entries()) this.tabHandles.set(`t${index + 1}`, candidate);

    this.refFrames.clear();
    const snapshots: FrameSnapshot[] = [];
    let index = 0;
    for (const frame of page.frames()) {
      const snapshot = await frame.evaluate((offset: number) => {
        const cleanup = Array.from(document.querySelectorAll('[data-robotest-ref]'));
        for (const node of cleanup) node.removeAttribute('data-robotest-ref');
        const role = (node: Element): string => node.getAttribute('role') ?? node.tagName.toLowerCase();
        const name = (node: Element): string | undefined =>
          node.getAttribute('aria-label') ?? node.getAttribute('data-testid')
          ?? node.getAttribute('name') ?? node.getAttribute('id') ?? undefined;
        const depth = (node: Element): number => {
          let count = 0;
          let parent = node.parentElement;
          while (parent !== null) { count += 1; parent = parent.parentElement; }
          return count;
        };
        const visible = (node: Element): boolean => {
          if (node.matches('script, style, noscript, template, option')) return false;
          const style = getComputedStyle(node);
          if (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
          const rect = node.getBoundingClientRect();
          return rect.width > 0 && rect.height > 0;
        };
        const candidates = Array.from(document.querySelectorAll('body *')).filter(visible);
        // 只取元素自身的文本节点：容器若带整页聚合文本，模型会从文本块里「看到」已关闭弹窗的按钮
        // 并反复点击不存在的目标（详设 3.2.3 的 elements 示例即自身可见文本）。
        const ownText = (node: Element): string => (node instanceof HTMLInputElement ? '' : Array.from(node.childNodes)
          .filter((child) => child.nodeType === Node.TEXT_NODE)
          .map((child) => child.textContent ?? '')
          .join(' ')
          .replace(/\s+/g, ' ')
          .trim()
          .slice(0, 200));
        const elements = candidates.map((node, position) => {
          const ref = `e${offset + position + 1}`;
          node.setAttribute('data-robotest-ref', ref);
          const input = node instanceof HTMLInputElement ? node : null;
          const text = ownText(node);
          return {
            ref,
            depth: depth(node),
            text,
            role: role(node),
            ...(name(node) === undefined ? {} : { name: name(node) }),
            ...(node.getAttribute('placeholder') === null ? {} : { placeholder: node.getAttribute('placeholder') ?? '' }),
            interactable: !node.hasAttribute('disabled') && !node.hasAttribute('readonly')
              && getComputedStyle(node).pointerEvents !== 'none',
            ...(input === null ? {} : { inputType: input.type }),
          };
        });
        const toasts = Array.from(document.querySelectorAll('[role="alert"], .toast')).filter(visible).map((node) =>
          (node.textContent ?? '').trim().slice(0, 200)).filter((text) => text.length > 0);
        // 弹窗关闭后 Element Plus 仍把节点留在 DOM，不过滤就会把已关闭弹窗当成本次界面，模型会一直点不存在的按钮
        const dialogs = Array.from(document.querySelectorAll('[role="dialog"]')).filter(visible).map((node) =>
          (node.textContent ?? '').trim().slice(0, 200)).filter((text) => text.length > 0);
        return {
          frameId: '',
          url: location.href,
          title: document.title,
          pageType: document.body?.dataset['pageType'] ?? 'page',
          toasts,
          dialogs,
          tabs: [],
          elements,
        };
      }, index);
      for (const element of snapshot.elements) this.refFrames.set(element.ref, frame);
      // 页面回调只返回可序列化快照；frameId / tabs 由进程侧补齐，避免把对象句柄跨边界传回。
      snapshots.push({
        frameId: snapshots.length === 0 ? 'main' : `f${snapshots.length + 1}`,
        url: snapshot.url,
        title: snapshot.title,
        pageType: snapshot.pageType,
        toasts: snapshot.toasts,
        dialogs: snapshot.dialogs,
        tabs,
        elements: snapshot.elements,
      });
      index += snapshot.elements.length;
    }
    const merged: DomSnapshot = {
      ...snapshots[0] ?? { frameId: 'main', url: page.url(), title: '', pageType: 'page', toasts: [], dialogs: [], tabs, elements: [] },
      elements: snapshots.flatMap((item) => item.elements),
      tabs,
    };
    const base = buildObservation(merged);
    if (overrides.semantic !== undefined) Object.assign(base.semantic, overrides.semantic);
    const revision = JSON.stringify({
      url: base.url,
      title: base.title,
      elements: base.elements.map((element) => [element.ref, element.text, element.role]),
    });
    return { observation: base, revision };
  }

  private async capturePng(page: Page): Promise<Uint8Array | undefined> {
    const raw = await page.screenshot({ type: 'png' });
    let bytes = Buffer.from(raw);
    if (bytes.length <= MAX_SCREENSHOT_BYTES) return bytes;
    for (let scale = 1; scale > 0.3; scale -= 0.2) {
      const dataUrl = `data:image/png;base64,${bytes.toString('base64')}`;
      const encoded = await page.evaluate(async ({ source, maxDimension }: { source: string; maxDimension: number }) => {
        const image = new Image();
        image.src = source;
        await image.decode();
        const ratio = Math.min(1, maxDimension / Math.max(image.width, image.height));
        const canvas = document.createElement('canvas');
        canvas.width = Math.max(1, Math.floor(image.width * ratio));
        canvas.height = Math.max(1, Math.floor(image.height * ratio));
        const context = canvas.getContext('2d');
        if (context === null) return null;
        context.drawImage(image, 0, 0, canvas.width, canvas.height);
        return canvas.toDataURL('image/png');
      }, { source: dataUrl, maxDimension: Math.floor(MAX_SCREENSHOT_DIMENSION * scale) });
      if (encoded === null) return undefined;
      const base64 = encoded.split(',')[1] ?? '';
      bytes = Buffer.from(base64, 'base64');
      if (bytes.length <= MAX_SCREENSHOT_BYTES) return bytes;
    }
    return undefined;
  }

  private async success(before: { revision: string }, screenshot = false, png?: Uint8Array): Promise<ExecutionOutcome> {
    const after = await this.settle();
    return {
      ok: true,
      observation: after.observation,
      stale: after.revision !== before.revision,
      ...(screenshot && png !== undefined ? { screenshot: png } : {}),
    };
  }

  /**
   * 动作回执必须描述「动作之后」的界面，但界面更新是异步的：点「确定」后前端要发请求、
   * 拿到回执才卸载弹窗。实测立即抓快照仍带 1 个弹窗与「6 / 50」的输入，模型据此原样再点一次
   * （第二次必然 not_found）。因此在这里等到界面连续两次快照一致且安静期达标，预算耗尽按当时界面返回。
   */
  private async settle(): Promise<{ observation: Observation; revision: string }> {
    let captured = await this.capture();
    const page = this.page;
    if (page === null) return captured;
    const deadline = Date.now() + SETTLE_BUDGET_MS;
    let quietSince = Date.now();
    while (Date.now() < deadline) {
      await page.waitForTimeout(SETTLE_INTERVAL_MS);
      let next: { observation: Observation; revision: string };
      try {
        next = await this.capture();
      } catch {
        // 导航/关页期间抓快照可能抛错：已有快照比丢掉整个动作回执更可诊断
        return captured;
      }
      if (next.revision === captured.revision) {
        if (Date.now() - quietSince >= SETTLE_QUIET_MS) return next;
        continue;
      }
      captured = next;
      quietSince = Date.now();
    }
    return captured;
  }

  private failure(reason: ReasonCode, before?: { observation: Observation; revision: string }): ExecutionOutcome {
    if (before === undefined) {
      return {
        ok: false,
        observation: {
          frameId: 'main',
          url: '',
          title: '',
          semantic: { pageType: 'error', toasts: [], dialogs: [] },
          tabs: [],
          elements: [],
          truncated: false,
        },
        reasonCode: reason,
        stale: false,
      };
    }
    return { ok: false, observation: before.observation, reasonCode: reason, stale: false };
  }
}
