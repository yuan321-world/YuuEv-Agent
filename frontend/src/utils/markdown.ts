import DOMPurify from 'dompurify'
import hljs from 'highlight.js'
import katex from 'katex'
import { Marked, type Tokens } from 'marked'

function escapeHtmlAttr(value: string): string {
  return value.replace(/[^a-zA-Z0-9_+#.-]/g, '').slice(0, 32)
}

const markedInstance = new Marked({
  breaks: true,
  gfm: true,
  renderer: {
    code({ text, lang }: Tokens.Code): string {
      const cleanLang = lang ? escapeHtmlAttr(lang.trim()) : ''
      const validLang = cleanLang && hljs.getLanguage(cleanLang) ? cleanLang : undefined
      const highlighted = validLang
        ? hljs.highlight(text, { language: validLang }).value
        : hljs.highlightAuto(text).value
      const langClass = validLang ? ` language-${validLang}` : ''
      const displayLang = cleanLang || 'code'
      return (
        `<div class="code-block">` +
        `<div class="code-block-header">` +
        `<span class="code-block-lang">${displayLang}</span>` +
        `<button type="button" class="code-copy-btn" data-copy-code="true">复制代码</button>` +
        `</div>` +
        `<pre><code class="hljs${langClass}">${highlighted}</code></pre>` +
        `</div>`
      )
    },
  },
})

function renderLatexExpressions(source: string): string {
  const withDisplayMath = source.replace(/\$\$([\s\S]+?)\$\$/g, (_, expr: string) => {
    try {
      return katex.renderToString(expr.trim(), { displayMode: true, throwOnError: false })
    } catch {
      return expr
    }
  })

  return withDisplayMath.replace(/(?<!\\)\$([^$\n]+?)\$/g, (_, expr: string) => {
    try {
      return katex.renderToString(expr.trim(), { displayMode: false, throwOnError: false })
    } catch {
      return expr
    }
  })
}

export function renderSafeMarkdown(markdown: string): string {
  if (!markdown) return ''
  const withMath = renderLatexExpressions(markdown)
  const rawHtml = markedInstance.parse(withMath, { async: false }) as string
  return DOMPurify.sanitize(rawHtml, {
    USE_PROFILES: { html: true, svg: true, mathMl: true },
    ADD_ATTR: ['data-copy-code'],
  })
}
