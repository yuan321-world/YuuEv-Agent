import DOMPurify from 'dompurify'
import hljs from 'highlight.js'
import katex from 'katex'
import { Marked, type Tokens } from 'marked'
import { detectRunnableCodeKind } from '@/utils/codePreview'

export interface RenderMarkdownOptions {
  enableCodePreview?: boolean
}

function escapeHtmlAttr(value: string): string {
  return value.replace(/[^a-zA-Z0-9_+#.-]/g, '').slice(0, 32)
}

function createMarkedInstance(enableCodePreview: boolean): Marked {
  return new Marked({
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
        const runnableKind = enableCodePreview ? detectRunnableCodeKind(cleanLang, text) : null
        const previewBtn = runnableKind
          ? `<button type="button" class="code-preview-btn" data-preview-code="true" data-preview-lang="${runnableKind}">运行预览</button>`
          : ''

        return (
          `<div class="code-block">` +
          `<div class="code-block-header">` +
          `<span class="code-block-lang">${displayLang}</span>` +
          `<div class="code-block-actions">` +
          `${previewBtn}` +
          `<button type="button" class="code-copy-btn" data-copy-code="true">复制代码</button>` +
          `</div>` +
          `</div>` +
          `<pre><code class="hljs${langClass}">${highlighted}</code></pre>` +
          `</div>`
        )
      },
    },
  })
}

const defaultMarked = createMarkedInstance(false)
const previewMarked = createMarkedInstance(true)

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

export function renderSafeMarkdown(
  markdown: string,
  options?: RenderMarkdownOptions
): string {
  if (!markdown) return ''
  const withMath = renderLatexExpressions(markdown)
  const parser = options?.enableCodePreview ? previewMarked : defaultMarked
  const rawHtml = parser.parse(withMath, { async: false }) as string
  return DOMPurify.sanitize(rawHtml, {
    USE_PROFILES: { html: true, svg: true, mathMl: true },
    ADD_ATTR: ['data-copy-code', 'data-preview-code', 'data-preview-lang'],
  })
}
