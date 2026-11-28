/// <reference types="vite/client" />

declare module '*.vue' {
  import type { DefineComponent } from 'vue'
  const component: DefineComponent<object, object, unknown>
  export default component
}

/** Desktop 预加载桥注入的只读配置；浏览器形态不存在该属性。 */
interface ElectronRuntimeConfig {
  readonly serverOrigin: string
  readonly publicOrigin: string
}

interface ElectronBridge {
  /** 旧壳缺少该方法时按 null 处理，保持浏览器同源行为。 */
  readonly getRuntimeConfig?: () => ElectronRuntimeConfig | null
}

interface Window {
  readonly electronBridge?: ElectronBridge
}
