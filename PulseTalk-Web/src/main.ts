import { createApp } from 'vue'
import { createPinia } from 'pinia'
import {
  ElAlert, ElAvatar, ElBadge, ElButton, ElCard, ElCheckbox, ElCheckboxGroup,
  ElDescriptions, ElDescriptionsItem, ElDialog, ElDrawer, ElDropdown, ElDropdownItem,
  ElDropdownMenu, ElEmpty, ElForm, ElFormItem, ElIcon, ElImage, ElInput, ElInputNumber,
  ElLoading, ElOption, ElPopover, ElRadio, ElRadioGroup, ElSelect, ElSkeleton, ElTag
} from 'element-plus'
import 'element-plus/dist/index.css'
import '@/assets/styles/global.scss'
import App from './App.vue'
import router from './router'

const app = createApp(App)

// Keep the shared template components explicit. Views import their own icons.
const components = {
  ElAlert, ElAvatar, ElBadge, ElButton, ElCard, ElCheckbox, ElCheckboxGroup,
  ElDescriptions, ElDescriptionsItem, ElDialog, ElDrawer, ElDropdown, ElDropdownItem,
  ElDropdownMenu, ElEmpty, ElForm, ElFormItem, ElIcon, ElImage, ElInput, ElInputNumber,
  ElOption, ElPopover, ElRadio, ElRadioGroup, ElSelect, ElSkeleton, ElTag
}
for (const [name, component] of Object.entries(components)) {
  app.component(name, component)
}

app.use(createPinia())
app.use(router)
app.use(ElLoading)

app.mount('#app')
