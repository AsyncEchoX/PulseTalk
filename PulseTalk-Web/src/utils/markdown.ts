import MarkdownIt from 'markdown-it'
import DOMPurify from 'dompurify'

const md = new MarkdownIt({ html: false, breaks: true, linkify: false })
md.disable('image')
md.validateLink = (url) => /^https?:\/\//i.test(url)

export function renderAnswer(source: string): string {
  const fragment = DOMPurify.sanitize(md.render(source), {
    RETURN_DOM_FRAGMENT: true,
    ALLOWED_TAGS: ['p','br','strong','em','s','a','ul','ol','li','h1','h2','h3','h4','h5','h6',
      'pre','code','table','thead','tbody','th','td','tr','blockquote','hr'],
    ALLOWED_ATTR: ['href', 'class', 'start'],
    ALLOW_DATA_ATTR: false,
    ALLOW_ARIA_ATTR: false
  })
  if (!fragment) return ''
  for (const link of fragment.querySelectorAll('a')) {
    if (!/^https?:\/\//i.test(link.getAttribute('href') || '')) link.removeAttribute('href')
    link.target = '_blank'
    link.rel = 'noopener noreferrer'
  }
  for (const pre of fragment.querySelectorAll('pre')) {
    const label = document.createElement('div')
    label.className = 'code-head'
    label.textContent = pre.querySelector('code')?.className.match(/^language-([\w+#.-]{1,24})$/)?.[1] || '代码'
    const button = document.createElement('button')
    button.type = 'button'
    button.className = 'code-copy'
    button.textContent = '复制代码'
    label.append(button)
    pre.prepend(label)
  }
  const root = document.createElement('div')
  root.append(fragment)
  return root.innerHTML
}
