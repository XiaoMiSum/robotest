import { get } from '@/services'
import type { FtEnvironmentListItem } from '@/types'

/** 计划只能绑定功能测试环境，不能误用接口测试环境的候选（详设 3.9） */
export function fetchFtEnvironments(): Promise<FtEnvironmentListItem[]> {
  return get('/project/ft-environments')
}
