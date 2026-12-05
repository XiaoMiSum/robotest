import { del, get, post, put } from '@/services'
import type { FtEnvironmentDetail, FtEnvironmentListItem, FtEnvironmentSavePayload, FtEnvironmentConnectionTestResult } from '@/types'

/** 计划只能绑定功能测试环境，不能误用接口测试环境的候选（详设 3.9） */
export function fetchFtEnvironments(): Promise<FtEnvironmentListItem[]> {
  return get('/project/ft-environments')
}

export function fetchFtEnvironment(id: string): Promise<FtEnvironmentDetail> {
  return get(`/project/ft-environments/${encodeURIComponent(id)}`)
}

export function createFtEnvironment(payload: FtEnvironmentSavePayload): Promise<FtEnvironmentDetail> {
  return post('/project/ft-environments', payload)
}

export function updateFtEnvironment(
  id: string,
  payload: FtEnvironmentSavePayload,
): Promise<FtEnvironmentDetail> {
  return put(`/project/ft-environments/${encodeURIComponent(id)}`, payload)
}

export function deleteFtEnvironment(id: string): Promise<boolean> {
  return del(`/project/ft-environments/${encodeURIComponent(id)}`)
}

export function setFtEnvironmentDefault(id: string): Promise<boolean> {
  return put(`/project/ft-environments/${encodeURIComponent(id)}/default`)
}

/** 已保存环境按全部入口 URL 只读探测；不落库、不阻断保存（详设 3.5.1） */
export function testFtEnvironmentConnection(
  id: string,
): Promise<FtEnvironmentConnectionTestResult> {
  return post(`/project/ft-environments/${encodeURIComponent(id)}/test-connection`)
}
