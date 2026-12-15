import type {
  ReceiveResultVO,
  RedPacketDetailVO,
  RedPacketReceiveRequest,
  RedPacketSendRequest,
  RedPacketSendVO
} from '@/types/redPacket'
import { request } from '@/utils/request'

/**
 * 发送红包
 */
export function sendRedPacket(data: RedPacketSendRequest): Promise<RedPacketSendVO> {
  return request<RedPacketSendVO>({
    url: '/api/chat/redPacket/send',
    method: 'POST',
    data
  })
}

/**
 * 领取红包
 */
export function receiveRedPacket(
  data: RedPacketReceiveRequest,
  silentError = false
): Promise<ReceiveResultVO> {
  return request<ReceiveResultVO>({
    url: '/api/chat/redPacket/receive',
    method: 'POST',
    data,
    silentError
  })
}

/**
 * 查询红包详情与领取记录
 */
export function getRedPacketDetail(
  redPacketId: string,
  pageNum = 1,
  pageSize = 20
): Promise<RedPacketDetailVO> {
  return request<RedPacketDetailVO>({
    url: '/api/chat/redPacket/',
    method: 'GET',
    params: { redPacketId, pageNum, pageSize }
  })
}
