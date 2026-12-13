# -*- coding: utf-8 -*-
"""天津科技大学教务数据桥接层。

登录沿用 tust_cas；课表/成绩使用 2026-12-13 实测确认的金智 URP 接口。
所有公开函数返回 JSON 字符串，便于 Chaquopy / Kotlin 直接解析。
"""

import html
import json
import re
import urllib.error
import urllib.parse
import urllib.request

import tust_cas as cas

JW_BASE = "https://jwxtxs.tust.edu.cn"
JW_SERVICE = JW_BASE + "/login"
WEEKLY_INDEX = "/student/personalSenate/giveLessonInfo/thisSemesterSchedule/weekLySchedule"
WEEKLY_CALLBACK = "/student/courseSelect/thisSemesterCurriculum/ajaxStudentSchedule/weekLySchedule/callback/"
TERM_SCORE_INDEX = "/student/integratedQuery/scoreQuery/thisTermScores/index"
ALL_SCORE_INDEX = "/student/integratedQuery/scoreQuery/allPassingScores/index"
SCHEME_SCORE_INDEX = "/student/integratedQuery/scoreQuery/schemeScores/index"
EXAM_INDEX = "/student/examinationManagement/examPlan/index"
FREE_CLASSROOM_INDEX = "/student/teachingResources/freeClassroom/index"
FREE_CLASSROOM_BASE = "/student/teachingResources/freeClassroom"
CLASSROOM_USE_INDEX = "/student/teachingResources/classroomUseStatus/index"
CLASSROOM_USE_BASE = "/student/teachingResources/classroomUseStatus"
MAX_WEEK = 24


def _ok(**kw):
    kw.setdefault("ok", True)
    return json.dumps(kw, ensure_ascii=False)


def _fail(status, message, **kw):
    kw.update(ok=False, status=status, message=message)
    return json.dumps(kw, ensure_ascii=False)


def configure(cookie_dir):
    """配置 CAS Cookie 落盘目录。"""
    cas.configure(cookie_dir)
    return _ok()


def reload_cookies():
    """WebView 登录写回 Cookie 后，重置 Python 内存会话。"""
    cas.reset_session()
    return _ok()


def login(account, password):
    """密码登录。需要多因子时返回 need_mfa，由 App 继续发码/提交。"""
    return cas.login(account, password, service=JW_SERVICE)


def mfa_state():
    return cas.mfa_state()


def mfa_send_code(kind="sms"):
    return cas.mfa_send_code(kind)


def mfa_submit(code, trust=False):
    """提交验证码，并以最终会话状态为准。

    学校曾出现 POST 返回失败、但随后会话已升级的情况，因此这里始终做一次
    session_state 兜底，避免把已成功的登录误判为失败。
    """
    result = json.loads(cas.mfa_submit(code, trust=trust))
    state = json.loads(cas.session_state(JW_SERVICE))
    mfa = json.loads(cas.mfa_state())
    if state.get("state") == "ok":
        return _ok(status="success", message="多因子认证通过", session_ok=True,
                   user_id=mfa.get("user_id", ""),
                   submit_ok=bool(result.get("ok")), final_url=state.get("final_url", ""))
    return json.dumps(result, ensure_ascii=False)


def session_state():
    state = json.loads(cas.session_state(JW_SERVICE))
    return json.dumps({k: v for k, v in state.items() if k != "ticket"}, ensure_ascii=False)


def logout():
    return cas.discard()


def _ensure_jw_session():
    entered = json.loads(cas.enter_service(JW_SERVICE, follow=True))
    if entered.get("status") not in ("ticket", "entered"):
        return json.dumps(entered, ensure_ascii=False)
    home = json.loads(cas.fetch(JW_BASE + "/mobile/index", referer=JW_BASE + "/"))
    if home.get("http") != 200:
        return _fail("jw_unavailable", "教务系统暂不可用", http=home.get("http"))
    return _ok()


def _xhr_get(path, referer):
    """带 URP 要求的 AJAX 头请求数据接口。"""
    opener = cas._session()
    url = urllib.parse.urljoin(JW_BASE, path)
    headers = {
        "User-Agent": cas.UA,
        "Accept": "application/json, text/javascript, */*; q=0.01",
        "X-Requested-With": "XMLHttpRequest",
        "Referer": urllib.parse.urljoin(JW_BASE, referer),
        "Accept-Language": "zh-CN,zh;q=0.9",
    }
    req = urllib.request.Request(url, headers=headers)
    try:
        resp = opener.open(req, timeout=30)
    except urllib.error.HTTPError as exc:
        resp = exc
    except Exception as exc:
        raise RuntimeError("教务数据请求失败：%s" % exc)
    raw = resp.read()
    cas._save_cookies()
    if resp.getcode() != 200:
        raise RuntimeError("教务数据接口返回 HTTP %d" % resp.getcode())
    return cas._text(raw)


def _xhr_post(path, referer, fields):
    opener = cas._session()
    url = urllib.parse.urljoin(JW_BASE, path)
    headers = {
        "User-Agent": cas.UA,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Referer": urllib.parse.urljoin(JW_BASE, referer),
        "Content-Type": "application/x-www-form-urlencoded",
        "Accept-Language": "zh-CN,zh;q=0.9",
    }
    req = urllib.request.Request(url, data=urllib.parse.urlencode(fields).encode("utf-8"), headers=headers)
    try:
        resp = opener.open(req, timeout=30)
    except urllib.error.HTTPError as exc:
        resp = exc
    except Exception as exc:
        raise RuntimeError("教务数据请求失败：%s" % exc)
    raw = resp.read()
    cas._save_cookies()
    if resp.getcode() != 200:
        raise RuntimeError("教务数据接口返回 HTTP %d" % resp.getcode())
    return cas._text(raw)


def _dynamic_url(html, marker):
    m = re.search(r'var\s+url\s*=\s*["\']([^"\']+)["\']', html or "")
    if m and marker in m.group(1):
        return m.group(1)
    m = re.search(r'["\'](/student/[^"\']*' + re.escape(marker) + r'[^"\']*)["\']', html or "")
    return m.group(1) if m else ""


def _bitmap_weeks(bitmap):
    return [i + 1 for i, ch in enumerate(bitmap or "") if ch == "1"]


def _weeks_from_text(text):
    text = (text or "").replace("，", ",").replace("；", ";").replace(" ", "")
    if not text:
        return []
    nums = []
    for part in re.split(r"[,;]", text):
        m = re.search(r"(\d+)\s*[-~至到]\s*(\d+)", part)
        if m:
            a, b = int(m.group(1)), int(m.group(2))
            nums.extend(range(a, b + 1))
        else:
            nums.extend(int(x) for x in re.findall(r"\d+", part))
    if "单" in text:
        nums = [n for n in nums if n % 2 == 1]
    if "双" in text:
        nums = [n for n in nums if n % 2 == 0]
    return sorted(set(n for n in nums if n > 0))


def _weeks_text(weeks):
    if not weeks:
        return ""
    parts = []
    start = prev = weeks[0]
    for n in weeks[1:]:
        if n == prev + 1:
            prev = n
            continue
        parts.append(str(start) if start == prev else "%d-%d" % (start, prev))
        start = prev = n
    parts.append(str(start) if start == prev else "%d-%d" % (start, prev))
    return ",".join(parts) + "周"


def _course_key(course):
    cid = course.get("id")
    if isinstance(cid, dict):
        return "%s|%s|%s" % (cid.get("executiveEducationPlanNumber", ""),
                              cid.get("coureNumber", ""), cid.get("coureSequenceNumber", ""))
    return str(cid or course.get("courseName") or "")


def _merge_course(target, course):
    slots = target.setdefault("timeAndPlaceList", [])
    seen = {str(s.get("id") or json.dumps(s, ensure_ascii=False, sort_keys=True)) for s in slots}
    for slot in course.get("timeAndPlaceList") or []:
        key = str(slot.get("id") or json.dumps(slot, ensure_ascii=False, sort_keys=True))
        if key not in seen:
            slots.append(slot)
            seen.add(key)


def _normalize_schedule(course_map):
    rows = []
    for course in course_map.values():
        name = str(course.get("courseName") or course.get("coureName") or "").strip()
        if not name:
            continue
        teacher = str(course.get("attendClassTeacher") or course.get("courseTeacher") or "").replace("*", "").strip()
        cid = course.get("id") if isinstance(course.get("id"), dict) else {}
        for slot in course.get("timeAndPlaceList") or []:
            try:
                day = int(slot.get("classDay"))
                start = int(slot.get("classSessions"))
                span = max(1, int(slot.get("continuingSession") or 1))
            except (TypeError, ValueError):
                continue
            if day not in range(1, 8) or start < 1:
                continue
            weeks = _bitmap_weeks(slot.get("classWeek"))
            if not weeks:
                weeks = _weeks_from_text(slot.get("weekDescription") or course.get("skzcs"))
            building = str(slot.get("teachingBuildingName") or "").strip()
            room = str(slot.get("classroomName") or "").strip()
            place = building + room if building and room else (room or building)
            rows.append({
                "course": name,
                "teacher": str(slot.get("courseTeacher") or teacher).strip(),
                "place": place,
                "campus": str(slot.get("campusName") or "").strip(),
                "week_day": day,
                "start_section": start,
                "end_section": start + span - 1,
                "weeks": weeks,
                "weeks_text": str(slot.get("weekDescription") or _weeks_text(weeks)).strip(),
                "code": str(cid.get("coureNumber") or slot.get("coureNumber") or ""),
            })
    rows.sort(key=lambda r: (r["week_day"], r["start_section"], r["end_section"], r["course"]))
    return rows


def fetch_schedule():
    """拉取本学期 1..24 周课表，按课程/时段去重后返回。"""
    ready = json.loads(_ensure_jw_session())
    if not ready.get("ok"):
        return json.dumps(ready, ensure_ascii=False)
    course_map = {}
    errors = []
    for week in range(1, MAX_WEEK + 1):
        try:
            body = _xhr_get(WEEKLY_CALLBACK + str(week), WEEKLY_INDEX)
            data = json.loads(body)
        except Exception as exc:
            errors.append({"week": week, "message": str(exc)})
            continue
        if not isinstance(data, dict):
            errors.append({"week": week, "message": "返回不是 JSON 对象"})
            continue
        groups = data.get("xkxx") or []
        for group in groups:
            if not isinstance(group, dict):
                continue
            for course in group.values():
                if not isinstance(course, dict):
                    continue
                key = _course_key(course)
                if not key:
                    continue
                if key not in course_map:
                    course_map[key] = dict(course)
                    course_map[key]["timeAndPlaceList"] = []
                else:
                    _merge_course(course_map[key], course)
    rows = _normalize_schedule(course_map)
    if not rows and errors:
        return _fail("schedule_failed", "课表接口请求失败", errors=errors[:3])
    return _ok(courses=rows, course_count=len({r["code"] or r["course"] for r in rows}),
               slot_count=len(rows), weeks_requested=MAX_WEEK, warnings=errors[:3])


def _number_text(value):
    if value is None:
        return ""
    text = str(value).strip()
    return text[:-2] if text.endswith(".0") else text


def _score_item(row, term=""):
    course = str(row.get("courseName") or row.get("coureName") or "").strip()
    if not course:
        return None
    cid = row.get("id") if isinstance(row.get("id"), dict) else {}
    score = row.get("courseScore")
    if score in (None, ""):
        score = row.get("cj") or row.get("zscj") or ""
    score = _number_text(score)
    term_code = str(row.get("termCode") or "").strip()
    term_name = str(row.get("termName") or "").strip()
    full_term = (term_code + " " + term_name).strip() or term
    return {
        "course": course,
        "score": score,
        "credit": _number_text(row.get("credit")),
        "gpa": _number_text(row.get("gradePoint") if row.get("gradePoint") not in (None, "") else row.get("gradePointScore")),
        "nature": str(row.get("coursePropertyName") or row.get("courseAttributeName") or "").strip(),
        "teacher": str(row.get("attendClassTeacher") or row.get("teacher") or "").strip(),
        "term": full_term,
        "code": str(cid.get("courseNumber") or row.get("courseNumber") or ""),
        "status": str(row.get("inputStatusExplain") or "").strip(),
        "exam_type": str(row.get("examTypeName") or "").strip(),
    }


def _parse_term_scores(data):
    if not isinstance(data, list):
        return []
    rows = []
    for block in data:
        if isinstance(block, dict) and isinstance(block.get("list"), list):
            rows.extend(block["list"])
    return [item for item in (_score_item(r) for r in rows) if item]


def _parse_grouped_scores(data):
    if not isinstance(data, dict) or not isinstance(data.get("lnList"), list):
        return []
    out = []
    for group in data["lnList"]:
        if not isinstance(group, dict):
            continue
        term = str(group.get("zxjxjhh") or group.get("cjbh") or "").strip()
        for row in group.get("cjList") or []:
            item = _score_item(row, term=term)
            if item:
                out.append(item)
    return out


def _fetch_score_source(index_path, marker):
    html = _xhr_get(index_path, "/mobile/index")
    callback = _dynamic_url(html, marker)
    if not callback:
        raise RuntimeError("成绩页未找到动态 callback")
    return json.loads(_xhr_get(callback, index_path))


def fetch_scores():
    """汇总本学期、全部及格、培养方案成绩，并按课程/学期去重。"""
    ready = json.loads(_ensure_jw_session())
    if not ready.get("ok"):
        return json.dumps(ready, ensure_ascii=False)
    items = []
    warnings = []
    sources = [
        ("term", TERM_SCORE_INDEX, "thisTermScores/data", _parse_term_scores),
        ("all", ALL_SCORE_INDEX, "allPassingScores/callback", _parse_grouped_scores),
        ("scheme", SCHEME_SCORE_INDEX, "schemeScores/callback", _parse_grouped_scores),
    ]
    for name, index, marker, parser in sources:
        try:
            data = _fetch_score_source(index, marker)
            items.extend(parser(data))
        except Exception as exc:
            warnings.append({"source": name, "message": str(exc)})
    unique = {}
    for item in items:
        key = "|".join([item.get("term", ""), item.get("code", ""), item.get("course", "")])
        unique[key] = item
    rows = list(unique.values())
    rows.sort(key=lambda r: (r.get("term", ""), r.get("course", "")), reverse=True)
    return _ok(items=rows, count=len(rows), warnings=warnings)


def _ready():
    ready = json.loads(_ensure_jw_session())
    return ready if ready.get("ok") else None


def _clean_text(fragment):
    return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", " ", fragment or ""))).strip()


def fetch_exams():
    """读取教务原生“考试安排”时间轴。"""
    ready = _ready()
    if not ready:
        return json.dumps(json.loads(_ensure_jw_session()), ensure_ascii=False)
    page = _xhr_get(EXAM_INDEX, "/mobile/index")
    records = []
    for part in page.split('class="timeline-item clearfix"')[1:]:
        title_match = re.search(r'<h5 class="widget-title smaller">(.*?)</h5>', part, re.S)
        date_match = re.search(r'<font[^>]*>(\d{8})</font>', part)
        if not title_match:
            continue
        starts = [p for p in (part.find("考试名称"), part.find("考试时间"), part.find("入场时间")) if p >= 0]
        raw_info = part[min(starts):] if starts else ""
        notice_raw = re.search(r"考试提示信息[:：]\s*(.*?)</span>", raw_info, re.S)
        if notice_raw:
            raw_info = raw_info[:notice_raw.end()]
        info = _clean_text(raw_info)
        date = date_match.group(1) if date_match else ""
        if len(date) == 8:
            date = "%s-%s-%s" % (date[:4], date[4:6], date[6:])
        time_match = re.search(r"(\d{2}:\d{2})\s*-\s*(\d{2}:\d{2})", info)
        place_match = re.search(r"地点[:：]\s*(.*?)\s*(?:座位号|准考证号|$)", info)
        seat_match = re.search(r"座位号[:：]\s*(.*?)\s*(?:准考证号|考试提示信息|$)", info)
        notice_match = re.search(r"考试提示信息[:：]\s*(.*)$", info)
        type_match = re.search(r"考试名称[:：]\s*(.*?)\s*考试时间", info)
        records.append({
            "course": _clean_text(title_match.group(1)),
            "exam_type": type_match.group(1).strip() if type_match else "期末考试",
            "date": date,
            "start": time_match.group(1) if time_match else "",
            "end": time_match.group(2) if time_match else "",
            "week": (re.search(r"(\d+)周", info).group(1) + "周") if re.search(r"(\d+)周", info) else "",
            "place": place_match.group(1).strip() if place_match else "",
            "seat": seat_match.group(1).strip() if seat_match else "",
            "notice": notice_match.group(1).strip() if notice_match else "",
            "detail": info,
        })
    records.sort(key=lambda r: (r["date"], r["start"]))
    return _ok(items=records, count=len(records))


def fetch_classroom_catalog():
    """读取校区与教学楼目录，数据来自教务空闲教室页面。"""
    ready = _ready()
    if not ready:
        return json.dumps(json.loads(_ensure_jw_session()), ensure_ascii=False)
    page = _xhr_get(FREE_CLASSROOM_INDEX, "/mobile/index")
    def read_var(name):
        m = re.search(r"var\s+" + name + r"\s*=\s*'([^']*)'", page, re.S)
        return json.loads(m.group(1)) if m else []
    campuses = [{"code": x.get("campusNumber", ""), "name": x.get("campusName", "")} for x in read_var("xqList")]
    raw = read_var("buildings")
    grouped = raw[0] if raw and isinstance(raw[0], dict) else {}
    buildings = []
    for campus_code, items in grouped.items():
        for item in items:
            ident = item.get("id") or {}
            name = item.get("teachingBuildingName") or ident.get("teachingBuildingNumber", "")
            buildings.append({"campus": campus_code, "code": ident.get("teachingBuildingNumber", ""), "name": name})
    return _ok(campuses=campuses, buildings=buildings)


def fetch_free_classrooms(campus, building, sections, dayplus=0, campus_name=""):
    """按校区、教学楼、节次查询空闲教室。"""
    ready = _ready()
    if not ready:
        return json.dumps(json.loads(_ensure_jw_session()), ensure_ascii=False)
    campus = str(campus or "").strip()
    building = str(building or "n").strip() or "n"
    sections = re.sub(r"[^0-9,]", "", str(sections or ""))
    if not campus or not sections:
        return _fail("invalid_args", "请选择校区、教学楼和节次")
    dayplus = max(0, min(7, int(dayplus or 0)))
    _xhr_post(FREE_CLASSROOM_BASE + "/today", FREE_CLASSROOM_INDEX,
              {"position": campus + "_" + building, "xqm": str(campus_name or "")})
    groups = []
    combined = {}
    campus_label = ""
    for section in sections.split(","):
        if not section:
            continue
        path = FREE_CLASSROOM_BASE + "/today/" + section + "?dayplus=" + str(dayplus)
        data = json.loads(_xhr_get(path, FREE_CLASSROOM_BASE + "/today"))
        campus_label = data.get("curxqm", campus_label)
        rooms = []
        for group in data.get("spareroomObjList") or []:
            building_name = group.get("acmcBuildingName", "")
            for room in group.get("claroom") or []:
                item = {
                    "building": building_name,
                    "room": room.get("classroom", ""),
                    "seats": room.get("classNumberOfSeats", ""),
                    "floor": room.get("szlc", ""),
                }
                rooms.append(item)
                combined[(item["building"], item["room"])] = item
        groups.append({"section": int(section), "items": rooms, "count": len(rooms)})
    rooms = list(combined.values())
    return _ok(items=rooms, count=len(rooms), groups=groups, campus=campus_label, sections=sections, dayplus=dayplus)


def fetch_classroom_use(campus, building, date="", room_type="", room="", min_seats="", max_seats=""):
    """读取教室使用状况，并计算每个教室的被占用节次。"""
    ready = _ready()
    if not ready:
        return json.dumps(json.loads(_ensure_jw_session()), ensure_ascii=False)
    campus = str(campus or "").strip()
    building = str(building or "").strip()
    if not campus or not building:
        return _fail("invalid_args", "请选择校区和教学楼")
    fields = {"xqh": campus, "jxlh": building, "jslx": str(room_type or ""),
              "jasm": str(room or ""), "zwFrom": str(min_seats or ""),
              "zwTo": str(max_seats or ""), "searchDate": str(date or "")}
    data = json.loads(_xhr_post(CLASSROOM_USE_BASE + "/jasInfo", CLASSROOM_USE_INDEX, fields))
    section_types = {x.get("jclxdm"): int(float(x.get("jcxss", 1))) for x in data.get("sectionType") or []}
    term = data.get("jhZxjxjhb") or {}
    mappings = {}
    for x in data.get("codeJclxdzb") or []:
        ident = x.get("id") or {}
        mappings[(ident.get("xqdm"), ident.get("xqlxdm"), ident.get("ksjc"))] = ident.get("skjc")
    occupied = {}
    for item in data.get("classroomTime") or []:
        ident = item.get("id") or {}
        room_key = (ident.get("campusNumber"), ident.get("teachingBuildingNumber"), ident.get("classroomNumber"))
        session_type = ident.get("sessiontype")
        unit = section_types.get(session_type, 1)
        if session_type == "02":
            start = mappings.get((term.get("xqdm"), term.get("xqlxdm"), ident.get("sessionstart")), ident.get("sessionstart", 1))
        else:
            start = (int(ident.get("sessionstart", 1)) - 1) * unit + 1
        start = int(start or 1)
        end = start - 1 + int(item.get("continingsession", 1)) * unit
        occupied.setdefault(room_key, set()).update(range(start, end + 1))
    rooms = []
    for item in data.get("classrooms") or []:
        ident = item.get("id") or {}
        key = (ident.get("campusNumber"), ident.get("teachingBuildingNumber"), ident.get("classroomNumber"))
        busy = sorted(occupied.get(key, set()))
        rooms.append({
            "room": item.get("classroomName", ""),
            "code": ident.get("classroomNumber", ""),
            "seats": item.get("placeNum", ""),
            "type": item.get("classroomTypeCode", ""),
            "occupied": busy,
            "occupied_text": _weeks_text(busy).replace("周", "节") if busy else "",
        })
    return _ok(items=rooms, count=len(rooms), date=data.get("date", ""), week=data.get("week", ""),
               section_count=data.get("jxzc", 0))
