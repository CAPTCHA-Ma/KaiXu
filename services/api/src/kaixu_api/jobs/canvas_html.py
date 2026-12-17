"""从 Canvas 富文本提取文件引用，仅保留供桌面排版的标签和文本。"""

import html
import re
import unicodedata
from html.parser import HTMLParser
from urllib.parse import urlsplit

from kaixu_api.modules.intake.privacy import redact

ID = r"[1-9][0-9]{0,19}"
MIME = re.compile(r"[a-z0-9.+_-]+/[a-z0-9.+_-]+", re.I | re.ASCII)
FORMATTING = set(
    "a b strong em i u s del code pre blockquote br hr p div span ul ol li h1 h2 h3 h4 h5 h6 "
    "table tbody thead tr th td sub sup".split()
)


def canvas_id(value: object) -> str:
    if not re.fullmatch(ID, str(value)):
        raise ValueError("invalid Canvas id")
    return str(value)


def safe_filename(value, identifier):
    fallback = f"canvas-{identifier}"
    if not isinstance(value, str):
        return fallback
    name = redact(value).strip()
    if (
        not name
        or len(name.encode("utf-8")) > 255
        or name.endswith(".")
        or any(unicodedata.category(c) in ("Cc", "Cf") for c in name)
        or re.search(r'[<>:"/\\|?*#%]', name)
        or re.fullmatch(
            r"CON|PRN|AUX|NUL|CONIN\$|CONOUT\$|(?:COM|LPT)[0-9¹²³]",
            name.split(".")[0].rstrip(),
            re.I,
        )
    ):
        return fallback
    return name


def same_origin(url, origin: str):
    base = urlsplit(origin)
    return (
        url.scheme == "https"
        and url.hostname == base.hostname
        and url.username is None
        and url.password is None
        and (url.port if url.port is not None else 443)
        == (base.port if base.port is not None else 443)
        and not url.netloc.endswith(":")
    )


def file_reference(raw: str, course: str, origin: str):
    if not raw or re.search(r"[\s\\\x00-\x1f\x7f]", raw) or raw.startswith("///"):
        return None
    try:
        url = urlsplit("https:" + raw if raw.startswith("//") else raw)
        if (url.scheme or url.netloc) and not same_origin(url, origin):
            return None
    except ValueError:
        return None
    path = url.path
    if not url.netloc:
        path = path.removeprefix("./")
        if path.startswith(("files/", "../files/")):
            path = f"/courses/{course}/" + path.removeprefix("../")
        elif path.startswith("courses/"):
            path = "/" + path
    match = re.fullmatch(rf"/courses/{course}/files/({ID})(?:/download|/preview)?/?", path)
    return match[1] if match else None


class CanvasHTML(HTMLParser):
    def __init__(self, course, origin):
        super().__init__()
        self.course = course
        self.origin = origin
        self.output = []
        self.links = {}
        self.anchor = None
        self.hidden = None

    def handle_starttag(self, tag, attrs):
        if self.hidden:
            return
        if tag in ("script", "style"):
            self.hidden = tag
            return
        if tag in FORMATTING:
            self.output.append(f"<{tag}>")
        if tag not in ("a", "img"):
            return
        if tag == "a":
            self.anchor = None
        values = dict(attrs)
        if len(attrs) != len(values):
            return
        target = values.get("href" if tag == "a" else "src")
        identifier = file_reference(target, self.course, self.origin)
        if identifier:
            hint = values.get("title") or values.get("alt") or ""
            if identifier not in self.links:
                self.links[identifier] = [hint]
                if tag == "a" and not hint:
                    self.anchor = identifier

    def handle_endtag(self, tag):
        if self.hidden:
            if self.hidden == tag:
                self.hidden = None
            return
        if tag in FORMATTING and tag not in ("br", "hr"):
            self.output.append(f"</{tag}>")
        if tag == "a":
            self.anchor = None

    def handle_data(self, data):
        if not self.hidden:
            self.output.append(html.escape(redact(data), quote=False))
            if self.anchor:
                self.links[self.anchor].append(data)


def canvas_body(course, origin, body, items):
    parser = CanvasHTML(course, origin)
    parser.feed(body)
    parser.close()
    files = {}
    for item in items:
        if not isinstance(item, dict):
            continue
        try:
            identifier = canvas_id(item.get("id"))
        except ValueError:
            continue
        if str(item.get("course_id", course)) != course:
            continue
        size = item.get("size")
        mime = item.get("content-type") or item.get("content_type")
        file = files.setdefault(identifier, {})
        file.setdefault("fileName", item.get("display_name") or item.get("filename"))
        if type(size) is int and 0 <= size < 2**63:
            file.setdefault("sizeBytes", size)
        if isinstance(mime, str) and len(mime) <= 128 and MIME.fullmatch(mime):
            file.setdefault("contentType", mime)
    for identifier, parts in parser.links.items():
        file = files.setdefault(identifier, {})
        if not file.get("fileName"):
            file["fileName"] = parts[0] or "".join(parts[1:])
    attachments = [
        {
            "sourceAttachmentId": identifier,
            "fileName": safe_filename(file.get("fileName"), identifier),
            "sizeBytes": file.get("sizeBytes"),
            "contentType": file.get("contentType"),
        }
        for identifier, file in files.items()
    ]
    return "".join(parser.output), attachments
