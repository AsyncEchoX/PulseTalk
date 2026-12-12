import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { getAccessToken, getStoredUser } from '@/utils/auth'

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/Login/index.vue'),
    meta: { requiresAuth: false, title: '登录 - 脉语 PulseTalk' }
  },
  {
    path: '/',
    component: () => import('@/layouts/MainLayout.vue'),
    meta: { requiresAuth: true },
    children: [
      {
        path: '',
        redirect: '/chat'
      },
      {
        path: 'chat',
        name: 'Chat',
        component: () => import('@/views/Chat/index.vue'),
        meta: { requiresAuth: true, title: '消息 - 脉语 PulseTalk' }
      },
      {
        path: 'contact',
        name: 'Contact',
        component: () => import('@/views/Contact/index.vue'),
        meta: { requiresAuth: true, title: '联系人 - 脉语 PulseTalk' }
      },
      {
        path: 'apply',
        name: 'FriendApply',
        component: () => import('@/views/FriendApply/index.vue'),
        meta: { requiresAuth: true, title: '好友申请 - 脉语 PulseTalk' }
      },
      {
        path: 'settings',
        name: 'Settings',
        component: () => import('@/views/Settings/index.vue'),
        meta: { requiresAuth: true, title: '设置 - 脉语 PulseTalk' }
      }
    ]
  },
  {
    path: '/:pathMatch(.*)*',
    redirect: '/chat'
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach((to, _from, next) => {
  if (to.meta.title) {
    document.title = String(to.meta.title)
  }
  const authed = Boolean(getAccessToken() && getStoredUser()?.userId)
  if (to.meta.requiresAuth !== false && !authed) {
    next('/login')
  } else if (to.path === '/login' && authed) {
    next('/chat')
  } else {
    next()
  }
})

export default router
