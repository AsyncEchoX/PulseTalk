export interface DemoAccount {
  id: string
  label: string
  nickname: string
  email: string
  password: string
  roleHint: string
}

/**
 * 本地演示模式预置账号（已在本地 MySQL 注册）
 * 可在登录页一键切换，或通过双浏览器标签页同时登录不同账号进行实时对聊
 */
export const DEMO_ACCOUNTS: DemoAccount[] = [
  {
    id: 'demo1',
    label: '演示账号 1',
    nickname: '林知夏',
    email: 'demo1@pulsetalk.local',
    password: 'Demo123456',
    roleHint: '主力调试账号（默认预填）'
  },
  {
    id: 'demo2',
    label: '演示账号 2',
    nickname: '陈默',
    email: 'demo2@pulsetalk.local',
    password: 'Demo123456',
    roleHint: '对聊测试账号 B'
  },
  {
    id: 'demo3',
    label: '演示账号 3',
    nickname: '苏晚晴',
    email: 'demo3@pulsetalk.local',
    password: 'Demo123456',
    roleHint: '群聊 / 抢红包测试账号 C'
  }
]

export const DEFAULT_DEMO_ACCOUNT = DEMO_ACCOUNTS[0]
export const AI_ASSISTANT_ID = '111111111'
