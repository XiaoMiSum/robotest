export interface ObservationElement {
  ref: string;
  depth: number;
  text: string;
  role: string;
  name?: string;
  placeholder?: string;
  interactable?: boolean;
}

export interface ObservationTab {
  handle: string;
  url: string;
  title: string;
  active: boolean;
}

export interface ObservationSemantic {
  pageType: string;
  toasts: string[];
  dialogs: string[];
  /** evaluate 原语的逐字回传结果，只作为审计观察，不参与决策。 */
  evaluateResult?: string;
}

/** 详设 3.2.3：观察对象统一结构，二进制截图不走帧、只以文件资源 UUID 引用。 */
export interface Observation {
  frameId: string;
  url: string;
  title: string;
  semantic: ObservationSemantic;
  tabs: ObservationTab[];
  elements: ObservationElement[];
  truncated: boolean;
  screenshotRef?: string;
}
