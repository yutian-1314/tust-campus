# -*- coding: utf-8 -*-
"""tust_bridge 离线测试：不访问网络，不包含账号或 Cookie。"""

import json
import os
import sys
import unittest
from unittest.mock import patch

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, "app", "src", "main", "python"))

import tust_bridge as b


def course(course_id="C1", name="高等数学", weeks="000000001111111100000000"):
    return {
        "id": {"executiveEducationPlanNumber": "2026-2027-1-1",
               "coureNumber": course_id, "coureSequenceNumber": "01"},
        "courseName": name,
        "attendClassTeacher": "张老师*",
        "skzcs": "9-16周",
        "timeAndPlaceList": [{
            "id": course_id + "-S1",
            "classDay": 2,
            "classSessions": 3,
            "continuingSession": 2,
            "classWeek": weeks,
            "weekDescription": "9-16周",
            "campusName": "泰达",
            "teachingBuildingName": "1-",
            "classroomName": "201",
            "courseTeacher": "",
        }],
    }


def weekly_payload(courses):
    return json.dumps({"allUnits": 3.0, "xkxx": [{"k%d" % i: c for i, c in enumerate(courses)}],
                       "dateList": [], "experimentList": []}, ensure_ascii=False)


class HelperTests(unittest.TestCase):
    def test_dynamic_url(self):
        html = '<script>var url = "/student/integratedQuery/scoreQuery/ABC/thisTermScores/data";</script>'
        self.assertEqual(b._dynamic_url(html, "thisTermScores/data"),
                         "/student/integratedQuery/scoreQuery/ABC/thisTermScores/data")
        self.assertEqual(b._dynamic_url(html, "allPassingScores/callback"), "")

    def test_weeks_from_text(self):
        self.assertEqual(b._weeks_from_text("1-3,5,7-8周"), [1, 2, 3, 5, 7, 8])
        self.assertEqual(b._weeks_from_text("1-8周(单)"), [1, 3, 5, 7])
        self.assertEqual(b._weeks_from_text("2-8双周"), [2, 4, 6, 8])

    def test_weeks_text(self):
        self.assertEqual(b._weeks_text([1, 2, 3, 5, 7, 8]), "1-3,5,7-8周")


class ScheduleTests(unittest.TestCase):
    def test_merge_and_normalize(self):
        c1 = course()
        c2 = course()
        target = {}
        target[b._course_key(c1)] = dict(c1)
        target[b._course_key(c1)]["timeAndPlaceList"] = []
        b._merge_course(target[b._course_key(c1)], c1)
        b._merge_course(target[b._course_key(c1)], c2)
        rows = b._normalize_schedule(target)
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["course"], "高等数学")
        self.assertEqual(rows[0]["teacher"], "张老师")
        self.assertEqual(rows[0]["place"], "1-201")
        self.assertEqual(rows[0]["weeks"], [9, 10, 11, 12, 13, 14, 15, 16])
        self.assertEqual(rows[0]["start_section"], 3)
        self.assertEqual(rows[0]["end_section"], 4)

    def test_fetch_schedule_deduplicates_weeks(self):
        calls = []

        def fake_xhr(path, referer):
            calls.append(path)
            if path.endswith("/1"):
                return weekly_payload([course()])
            return weekly_payload([course()])

        with patch.object(b, "_ensure_jw_session", return_value=b._ok()), \
             patch.object(b, "_xhr_get", side_effect=fake_xhr):
            result = json.loads(b.fetch_schedule())
        self.assertTrue(result["ok"])
        self.assertEqual(result["course_count"], 1)
        self.assertEqual(result["slot_count"], 1)
        self.assertEqual(len(calls), 24)


    def test_fetch_schedule_handles_unavailable_session(self):
        with patch.object(b, "_ensure_jw_session", return_value=json.dumps({"ok": False, "status": "network", "message": "请连接 VPN"})), \
             patch.object(b, "_xhr_get") as xhr:
            result = json.loads(b.fetch_schedule())
        self.assertFalse(result["ok"])
        self.assertEqual(result["message"], "请连接 VPN")
        xhr.assert_not_called()


class ScoreTests(unittest.TestCase):
    def test_term_scores_mapping(self):
        row = {
            "courseName": "军事技能训练", "courseScore": "", "credit": 2.0,
            "gradePoint": 0.0, "coursePropertyName": "必修", "examTypeName": "考试",
            "termCode": "2026-2027", "termName": "秋", "inputStatusExplain": "尚未录入",
            "id": {"courseNumber": "S240100320"},
        }
        items = b._parse_term_scores([{"state": "1", "list": [row]}])
        self.assertEqual(len(items), 1)
        self.assertEqual(items[0]["course"], "军事技能训练")
        self.assertEqual(items[0]["score"], "")
        self.assertEqual(items[0]["nature"], "必修")
        self.assertEqual(items[0]["term"], "2026-2027 秋")
        self.assertEqual(items[0]["code"], "S240100320")
        self.assertEqual(items[0]["status"], "尚未录入")
        self.assertEqual(items[0]["credit"], "2")
        self.assertEqual(items[0]["gpa"], "0")

    def test_grouped_scores_mapping(self):
        data = {"lnList": [{"zxjxjhh": "2025-2026-1-1", "cjList": [{
            "courseName": "程序设计", "cj": "88.0", "credit": "3",
            "gradePointScore": "3.7", "courseAttributeName": "专业课",
            "attendClassTeacher": "李老师", "id": {"courseNumber": "C100"},
        }]}]}
        items = b._parse_grouped_scores(data)
        self.assertEqual(items[0]["score"], "88")
        self.assertEqual(items[0]["gpa"], "3.7")
        self.assertEqual(items[0]["term"], "2025-2026-1-1")

    def test_fetch_scores_merges_sources(self):
        term = [{"state": "1", "list": [{
            "courseName": "课程A", "courseScore": "90", "credit": 2,
            "gradePoint": 4.0, "coursePropertyName": "必修", "termCode": "2026-2027",
            "termName": "秋", "id": {"courseNumber": "A"},
        }]}]
        grouped = {"lnList": [{"zxjxjhh": "2025-2026-1-1", "cjList": [{
            "courseName": "课程B", "cj": "85", "credit": 3, "id": {"courseNumber": "B"},
        }]}]}

        def fake_source(index, marker):
            return term if "thisTermScores" in index else grouped

        with patch.object(b, "_ensure_jw_session", return_value=b._ok()), \
             patch.object(b, "_fetch_score_source", side_effect=fake_source):
            result = json.loads(b.fetch_scores())
        self.assertTrue(result["ok"])
        self.assertEqual(result["count"], 2)
        self.assertEqual({x["course"] for x in result["items"]}, {"课程A", "课程B"})


class ExtraJwTests(unittest.TestCase):
    def test_exam_timeline_parser(self):
        page = '''<div class="timeline-item clearfix"><font>20261224</font>
        <h5 class="widget-title smaller">（K1）C语言程序设计</h5>
        考试名称:&nbsp;期末考试</br>考试时间:&nbsp;17周&nbsp;2026-12-24&nbsp;13:30-15:10
        地点:&nbsp;泰达西院&nbsp;8-&nbsp;4阶梯(d)</br>座位号:&nbsp;15
        <span>考试提示信息：&nbsp;无</span></div>'''
        with patch.object(b, "_ready", return_value={"ok": True}), \
             patch.object(b, "_xhr_get", return_value=page):
            result = json.loads(b.fetch_exams())
        self.assertEqual(result["count"], 1)
        row = result["items"][0]
        self.assertEqual(row["date"], "2026-12-24")
        self.assertEqual(row["start"], "13:30")
        self.assertEqual(row["seat"], "15")
        self.assertEqual(row["notice"], "无")

    def test_classroom_catalog_parser(self):
        page = '''<script>var xqList = '[{"campusName":"泰达西院","campusNumber":"04"}]';
        var buildings = '[{"04":[{"id":{"campusNumber":"04","teachingBuildingNumber":"10"},"teachingBuildingName":"10-"}]}]';</script>'''
        with patch.object(b, "_ready", return_value={"ok": True}), \
             patch.object(b, "_xhr_get", return_value=page):
            result = json.loads(b.fetch_classroom_catalog())
        self.assertEqual(result["campuses"][0]["name"], "泰达西院")
        self.assertEqual(result["buildings"][0]["code"], "10")

    def test_free_classroom_flatten(self):
        payload = json.dumps({"curxqm": "泰达西院", "spareroomObjList": [
            {"acmcBuildingName": "10-", "claroom": [{"classroom": "409(d)", "classNumberOfSeats": "96", "szlc": "4"}]}
        ]}, ensure_ascii=False)
        with patch.object(b, "_ready", return_value={"ok": True}), \
             patch.object(b, "_xhr_post", return_value="ok"), \
             patch.object(b, "_xhr_get", return_value=payload):
            result = json.loads(b.fetch_free_classrooms("04", "10", "3,4,5", campus_name="泰达西院"))
        self.assertEqual(result["count"], 1)
        self.assertEqual(result["items"][0]["room"], "409(d)")
        self.assertEqual(result["groups"][0]["section"], 3)
        self.assertEqual(result["groups"][0]["count"], 1)

    def test_classroom_use_occupancy(self):
        payload = json.dumps({
            "date": "2026-12-13", "week": 7, "jxzc": 13,
            "sectionType": [{"jclxdm": "01", "jcxss": 1.0}],
            "codeJclxdzb": [], "jhZxjxjhb": {},
            "classrooms": [{"classroomName": "110(d)", "placeNum": "144", "classroomTypeCode": "1",
                            "id": {"campusNumber": "04", "teachingBuildingNumber": "10", "classroomNumber": "110(d)"}}],
            "classroomTime": [{"id": {"campusNumber": "04", "teachingBuildingNumber": "10", "classroomNumber": "110(d)",
                                      "sessiontype": "01", "sessionstart": 3}, "continingsession": 2}]
        }, ensure_ascii=False)
        with patch.object(b, "_ready", return_value={"ok": True}), \
             patch.object(b, "_xhr_post", return_value=payload):
            result = json.loads(b.fetch_classroom_use("04", "10", "2026-12-13"))
        self.assertEqual(result["items"][0]["occupied"], [3, 4])

    def test_free_classroom_rejects_empty_sections(self):
        with patch.object(b, "_ready", return_value={"ok": True}):
            result = json.loads(b.fetch_free_classrooms("04", "10", ""))
        self.assertFalse(result["ok"])
        self.assertEqual(result["status"], "invalid_args")


class MfaTests(unittest.TestCase):
    def test_submit_uses_final_session_state(self):
        failed = json.dumps({"ok": False, "status": "mfa_failed", "message": "验证码错误"})
        ok_state = json.dumps({"ok": True, "state": "ok", "ticket": "secret", "final_url": "/mobile/index"})
        with patch.object(b.cas, "mfa_submit", return_value=failed), \
             patch.object(b.cas, "session_state", return_value=ok_state), \
             patch.object(b.cas, "mfa_state", return_value=json.dumps({"user_id": "test-user"})):
            result = json.loads(b.mfa_submit("123456", trust=False))
        self.assertTrue(result["ok"])
        self.assertTrue(result["session_ok"])
        self.assertFalse(result["submit_ok"])
        self.assertNotIn("ticket", result)
        self.assertEqual(result["user_id"], "test-user")


if __name__ == "__main__":
    unittest.main(verbosity=2)
