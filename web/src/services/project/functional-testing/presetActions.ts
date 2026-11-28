import { get, put } from '@/services'
import type { FtPresetActionDTO, FtPresetActions } from '@/types'

export function fetchFtPresetActions(): Promise<FtPresetActions> {
  return get('/project/ft-preset-actions')
}

export function saveFtPresetActions(steps: FtPresetActionDTO[]): Promise<boolean> {
  return put('/project/ft-preset-actions', { steps })
}
