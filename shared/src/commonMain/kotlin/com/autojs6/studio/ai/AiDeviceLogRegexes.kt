package com.autojs6.studio.ai

/** 运行日志错误提取用的预编译正则，避免每次采集日志都重新编译。 */
internal val LOG_ERROR_EXPLICIT_RE = Regex("""(?:^|\s)[A-Za-z]*(?:Error|Exception)\s*:|未找到|超时|失败|报错|异常|timeout""", RegexOption.IGNORE_CASE)
internal val LOG_ERROR_KEYWORD_RE = Regex("""\b(?:error|exception|fail(?:ed|ure)?|timeout)\b""", RegexOption.IGNORE_CASE)
internal val LOG_ERROR_BENIGN_RE = Regex("""\b(?:no|without|0)\s+errors?\b|\berror\s*[:=]\s*(?:null|none|false|0)\b|^\s*(?:ok|success|成功)\b""", RegexOption.IGNORE_CASE)
