export type RunnableCodeKind = 'html' | 'svg'

export interface CodePreviewArtifact {
  id: string
  title: string
  language: RunnableCodeKind
  code: string
  messageKey?: string
  blockIndex?: number
}

interface ParsedFenceBlock {
  index: number
  lang: string
  code: string
}

const FENCE_RE = /```([^\n`]*)\n([\s\S]*?)```/g

export function detectRunnableCodeKind(lang: string, code: string): RunnableCodeKind | null {
  const normalized = lang.trim().toLowerCase()
  const trimmed = code.trim()
  if (!trimmed) return null

  if (normalized === 'html' || normalized === 'htm') {
    return 'html'
  }
  if (normalized === 'svg') {
    return 'svg'
  }
  if (normalized === 'xml' && /<svg[\s>]/i.test(trimmed)) {
    return 'svg'
  }
  if (!normalized || normalized === 'code' || normalized === 'text') {
    if (/^<!doctype\s+html/i.test(trimmed) || /<html[\s>]/i.test(trimmed)) {
      return 'html'
    }
    if (/^<svg[\s>]/i.test(trimmed)) {
      return 'svg'
    }
  }
  return null
}

function extractTitleFromCode(code: string, language: RunnableCodeKind): string {
  if (language === 'html') {
    const titleMatch = code.match(/<title[^>]*>([^<]{1,48})<\/title>/i)
    if (titleMatch?.[1]?.trim()) {
      return titleMatch[1].trim()
    }
    const h1Match = code.match(/<h1[^>]*>([^<]{1,40})<\/h1>/i)
    if (h1Match?.[1]?.trim()) {
      return h1Match[1].trim()
    }
    return 'HTML 实时预览'
  }
  const svgTitle = code.match(/<title[^>]*>([^<]{1,48})<\/title>/i)
  if (svgTitle?.[1]?.trim()) {
    return svgTitle[1].trim()
  }
  return 'SVG 矢量预览'
}

function parseFencedBlocks(markdown: string): ParsedFenceBlock[] {
  const blocks: ParsedFenceBlock[] = []
  let idx = 0
  for (const match of markdown.matchAll(FENCE_RE)) {
    blocks.push({
      index: idx,
      lang: (match[1] ?? '').trim().toLowerCase(),
      code: match[2] ?? '',
    })
    idx += 1
  }
  return blocks
}

function isCompleteHtmlDocument(code: string): boolean {
  return /<!doctype\s+html/i.test(code) || /<html[\s>]/i.test(code)
}

function combineWithSiblingAssets(
  htmlCode: string,
  allBlocks: ParsedFenceBlock[]
): string {
  if (isCompleteHtmlDocument(htmlCode)) {
    return htmlCode
  }
  const cssParts = allBlocks
    .filter((b) => b.lang === 'css')
    .map((b) => b.code.trim())
    .filter(Boolean)
  const jsParts = allBlocks
    .filter((b) => b.lang === 'js' || b.lang === 'javascript')
    .map((b) => b.code.trim())
    .filter(Boolean)

  if (cssParts.length === 0 && jsParts.length === 0) {
    return htmlCode
  }

  const styleTag =
    cssParts.length > 0 && !/<style[\s>]/i.test(htmlCode)
      ? `<style>\n${cssParts.join('\n\n')}\n</style>`
      : ''
  const scriptTag =
    jsParts.length > 0 && !/<script[\s>]/i.test(htmlCode)
      ? `<script>\n${jsParts.join('\n\n')}\n</script>`
      : ''

  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  ${styleTag}
</head>
<body>
${htmlCode}
${scriptTag}
</body>
</html>`
}

export function buildArtifactFromCodeBlock(params: {
  rawCode: string
  language: RunnableCodeKind
  messageMarkdown?: string
  messageKey?: string
  blockIndex?: number
}): CodePreviewArtifact {
  const { rawCode, language, messageMarkdown, messageKey, blockIndex } = params
  let finalCode = rawCode
  if (language === 'html' && messageMarkdown) {
    const blocks = parseFencedBlocks(messageMarkdown)
    finalCode = combineWithSiblingAssets(rawCode, blocks)
  }

  return {
    id: `${messageKey ?? 'preview'}_${blockIndex ?? 0}_${Date.now()}`,
    title: extractTitleFromCode(finalCode, language),
    language,
    code: finalCode,
    messageKey,
    blockIndex,
  }
}

export function extractLatestRunnableArtifact(
  markdown: string,
  messageKey?: string
): CodePreviewArtifact | null {
  if (!markdown) return null
  const blocks = parseFencedBlocks(markdown)
  for (let i = blocks.length - 1; i >= 0; i--) {
    const b = blocks[i]
    if (!b) continue
    const kind = detectRunnableCodeKind(b.lang, b.code)
    if (kind) {
      return buildArtifactFromCodeBlock({
        rawCode: b.code,
        language: kind,
        messageMarkdown: markdown,
        messageKey,
        blockIndex: b.index,
      })
    }
  }
  return null
}

function buildErrorBridgeScript(channelToken: string): string {
  const safeToken = JSON.stringify(channelToken)
  return `<script>
(function () {
  var TOKEN = ${safeToken};
  function send(level, msg) {
    try {
      window.parent.postMessage({ __yuuevPreview: true, token: TOKEN, level: level, message: String(msg || '') }, '*');
    } catch (e) {}
  }
  window.addEventListener('error', function (ev) {
    var detail = ev && ev.message ? ev.message : 'Script runtime error';
    if (ev && ev.lineno) detail += ' (line ' + ev.lineno + ')';
    send('error', detail);
  });
  window.addEventListener('unhandledrejection', function (ev) {
    var reason = ev && ev.reason ? (ev.reason.message || String(ev.reason)) : 'Unhandled Promise rejection';
    send('error', 'Promise: ' + reason);
  });
  var origErr = console.error;
  console.error = function () {
    try {
      var parts = Array.prototype.slice.call(arguments).map(function (a) {
        if (a instanceof Error) return a.message;
        if (typeof a === 'object' && a !== null) {
          try { return JSON.stringify(a); } catch (_) { return String(a); }
        }
        return String(a);
      });
      send('error', parts.join(' '));
    } catch (_) {}
    if (origErr) return origErr.apply(console, arguments);
  };
})();
</script>`
}

export function buildSandboxedSrcdoc(
  code: string,
  language: RunnableCodeKind,
  channelToken: string
): string {
  const bridge = buildErrorBridgeScript(channelToken)

  if (language === 'svg') {
    return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  ${bridge}
  <style>
    * { box-sizing: border-box; }
    html, body {
      margin: 0;
      width: 100%;
      height: 100%;
      display: flex;
      align-items: center;
      justify-content: center;
      background: #fafafa;
      padding: 16px;
      overflow: auto;
    }
    svg {
      max-width: 100%;
      max-height: 100%;
      height: auto;
    }
  </style>
</head>
<body>
${code}
</body>
</html>`
  }

  const trimmed = code.trim()
  if (isCompleteHtmlDocument(trimmed)) {
    if (/<head[^>]*>/i.test(trimmed)) {
      return trimmed.replace(/<head[^>]*>/i, (matched) => `${matched}\n${bridge}`)
    }
    if (/<html[^>]*>/i.test(trimmed)) {
      return trimmed.replace(/<html[^>]*>/i, (matched) => `${matched}\n<head>${bridge}</head>`)
    }
    return `${bridge}\n${trimmed}`
  }

  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  ${bridge}
  <style>
    body {
      margin: 0;
      padding: 16px;
      font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'Microsoft YaHei', sans-serif;
      color: #171717;
      background: #ffffff;
    }
  </style>
</head>
<body>
${trimmed}
</body>
</html>`
}
