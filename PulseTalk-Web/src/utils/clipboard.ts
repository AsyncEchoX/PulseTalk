import { ElMessage } from 'element-plus'

export async function copyText(text: string) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制')
  } catch {
    ElMessage.warning('浏览器未允许复制，请选中文字后手动复制')
  }
}
