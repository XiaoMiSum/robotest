import type { Observation, ObservationElement, ObservationTab } from '../protocol/observation.js';

export interface DomSnapshotElement {
  depth: number;
  text: string;
  role: string;
  name?: string;
  placeholder?: string;
  interactable: boolean;
  /** 只用于判别敏感字段；password 的 value 一律不进观察。 */
  inputType?: string;
}

export interface DomSnapshot {
  frameId: string;
  url: string;
  title: string;
  pageType: string;
  toasts: string[];
  dialogs: string[];
  tabs: ObservationTab[];
  elements: DomSnapshotElement[];
}

export interface ObservationLimits {
  maxElements: number;
  maxBytes: number;
}

export const DEFAULT_OBSERVATION_LIMITS: ObservationLimits = {
  maxElements: 1000,
  maxBytes: 128 * 1024,
};

/** 详设 4.3：裁剪 → ref 分配 → 截断；观察结构本身不含任何输入值。 */
export function buildObservation(snapshot: DomSnapshot, limits: ObservationLimits = DEFAULT_OBSERVATION_LIMITS): Observation {
  const elements: ObservationElement[] = snapshot.elements.slice(0, limits.maxElements).map((element, index) => {
    const result: ObservationElement = {
      ref: `e${index + 1}`,
      depth: element.depth,
      // 密码框的可访问文本可能来自 value；只保留名称，杜绝明文进入轨迹与模型上下文。
      text: element.inputType === 'password' ? (element.name ?? '') : element.text,
      role: element.role,
      interactable: element.interactable,
    };
    if (element.name !== undefined) result.name = element.name;
    if (element.placeholder !== undefined) result.placeholder = element.placeholder;
    return result;
  });

  const base: Observation = {
    frameId: snapshot.frameId,
    url: snapshot.url,
    title: snapshot.title,
    semantic: { pageType: snapshot.pageType, toasts: snapshot.toasts, dialogs: snapshot.dialogs },
    tabs: snapshot.tabs,
    elements,
    truncated: snapshot.elements.length > limits.maxElements,
  };

  while (Buffer.byteLength(JSON.stringify(base), 'utf8') > limits.maxBytes && base.elements.length > 0) {
    base.elements.pop();
    base.truncated = true;
  }
  return base;
}
