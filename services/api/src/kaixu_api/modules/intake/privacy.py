"""来源候选与早期回执共用的脱敏规则。不把上游查询参数当成文件身份。"""

import html
import re
from urllib.parse import unquote

SENSITIVE = re.compile(
    r"(?:verifier|(?:access|refresh|auth|id)[_-]?token|token|api[_-]?key|"
    r"signature|sig|x-(?:amz|goog)-[\w-]+|awsaccesskeyid|policy|key-pair-id|"
    r"password|authorization|credential|secret|pat)\s*(?:=|:)\s*"
    r"""(?:"[^"]*"|'[^']*'|(?:bearer\s+)?[^\s<>"']*)""",
    re.I,
)
QUERY = re.compile(r"""((?:https?://|(?<![\w/.-])/)[^\s<>"'?#]*)[?#][^\s<>"']*""", re.I)
CONTROL = re.compile(r"[\x00-\x1f\x7f-\x9f]")
LOCAL_PATH = re.compile(
    r"\bfile:|[a-z]:[/\\]|\\|(?<![a-z0-9._/-])/[^\s]|(?:^|\s)~/",
    re.I,
)
MARKUP = re.compile(r"<(?:[/!?]|[a-z][^<>]*>)", re.I)


def decoded(text: str) -> str:
    for _ in range(4):
        value = html.unescape(unquote(text))
        if value == text:
            return text
        text = value
    return text


def redact(text: str) -> str:
    """原样保留一般文本。对编码过的签名同样先识别再移除。"""
    value = decoded(text)
    clean = QUERY.sub(r"\1", value) if "?" in value or "#" in value else value
    clean = SENSITIVE.sub("[已隐藏]", clean)
    clean = re.sub(r"(?i)\bbearer\s+[^\s<>\"']+", "[已隐藏]", clean)
    if clean == value:
        return text
    if ("<" in clean or ">" in clean) and "<" not in text and ">" not in text:
        clean = html.escape(clean, quote=False)
    return clean.replace("\x00", "")


def scrub(value):
    if isinstance(value, str):
        return redact(value)
    if isinstance(value, list):
        return [scrub(item) for item in value]
    if isinstance(value, dict):
        return {
            key: scrub(item) for key, item in value.items() if not SENSITIVE.fullmatch(key + "=")
        }
    return value


def plain(text: str):
    value = decoded(text)
    if (
        CONTROL.search(text)
        or CONTROL.search(value)
        or LOCAL_PATH.search(re.sub(r"https?://[^\s\\]+", "", value, flags=re.I))
        or MARKUP.search(value)
    ):
        raise ValueError("invalid local selection")


def locator(value) -> bool:
    return (
        isinstance(value, str)
        and 1 <= len(value) <= 256
        and value == value.strip()
        and not re.search(r"[/\\?#]", decoded(value))
        and not CONTROL.search(decoded(value))
        and redact(value) == value
    )
