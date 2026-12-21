// Readiness checks only inspect table structure. Return field values on explicit confirmation.
(readyOnly => {
    if (location.origin !== 'https://1.tongji.edu.cn' ||
        location.pathname.replace(/\/$/, '') !== '/GraduateStudentTimeTable') return null;

    const rows = [];
    function text(cell) {
        const node = cell?.querySelector('.el-popover__reference') || cell?.querySelector('.cell') || cell;
        return (node?.innerText || node?.textContent || '').trim().replace(/\s+/g, ' ');
    }
    function rooms(cell) {
        const node = cell?.querySelector('.cell') || cell;
        const value = node?.querySelector('[title]')?.title || node?.title || cell?.title ||
            node?.innerText || node?.textContent || '';
        return value.split(/[\r\n;；,，]+/).map(s => s.trim()).filter(s => s && !/^[-—]+$/.test(s));
    }
    function collect(doc) {
        // Element UI uses separate tables for the header, body and fixed-column copies.
        for (const root of doc.querySelectorAll('.el-table, table')) {
            if (!root.getClientRects().length || root.parentElement?.closest('.el-table')) continue;
            const header = root.querySelector('.el-table__header-wrapper thead tr, thead tr');
            if (!header) continue;
            const labels = Array.from(header.cells, cell => text(cell).replace(/\s/g, ''));
            const index = (...keys) => keys.map(k => labels.indexOf(k)).find(i => i >= 0)
                ?? keys.map(k => labels.findIndex(s => s.startsWith(k))).find(i => i >= 0);
            const name = index('课程名称', '课程名');
            const time = index('上课时间', '课程时间', '时间');
            if (name == null || time == null) continue;
            const code = index('课程序号', '课程编号', '课程代码');
            const newer = index('新课程序号');
            const teacher = index('教师', '教师姓名', '授课教师', '任课教师', '上课教师', '老师');
            const room = index('上课地点', '上课教室', '授课地点', '教学地点', '上课场地', '上课地址', '教室', '地点');
            const body = root.querySelector('.el-table__body-wrapper tbody') || root.querySelector('tbody');
            if (root.querySelector('.el-loading-mask')?.getClientRects().length) continue;
            for (const row of body?.rows || []) {
                if (readyOnly) {
                    if (row.cells[name] && row.cells[time] && row.getClientRects().length) return true;
                    continue;
                }
                const field = i => text(row.cells[i]);
                if (!field(name)) continue;
                const course = { name: field(name), code: field(code) || field(newer), teacher: field(teacher) };
                const times = field(time).split(/[,，;；、\s]*(?=(?:星期|周)[一二三四五六日天])/).filter(Boolean);
                const places = rooms(row.cells[room]);
                // Only pair multiple classrooms by position when counts agree.
                const common = [...new Set(places)].join('、');
                for (const [i, part] of times.entries()) {
                    const inline = part.match(/^(.+?[\]】)）])\s*(?:上课地点|地点|教室)\s*[:：]\s*(.+)$/);
                    rows.push({ ...course, time: inline?.[1] || part,
                        room: inline?.[2] || (places.length === times.length ? places[i] : common) });
                }
                if (!times.length) rows.push({ ...course, time: '', room: common });
            }
        }
    }
    if (collect(document)) return true;
    for (const frame of document.querySelectorAll('iframe, frame')) {
        if (frame.getClientRects().length && frame.contentDocument && collect(frame.contentDocument)) return true;
    }
    return readyOnly ? false : rows;
})
