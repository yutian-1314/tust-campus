package com.schedule.tust.data

data class TustCourse(
    val name: String,
    val teacher: String,
    val place: String,
    val campus: String,
    val weekDay: Int,
    val startSection: Int,
    val endSection: Int,
    val weeks: List<Int>,
    val weeksText: String,
    val code: String,
)

data class TustScore(
    val course: String,
    val score: String,
    val credit: String,
    val gpa: String,
    val nature: String,
    val teacher: String,
    val term: String,
    val code: String,
    val status: String,
    val examType: String,
)

data class TustExam(
    val course: String,
    val examType: String,
    val date: String,
    val start: String,
    val end: String,
    val week: String,
    val place: String,
    val seat: String,
    val notice: String,
)

data class ClassroomOption(val code: String, val name: String, val campus: String = "")
data class ClassroomCatalog(val campuses: List<ClassroomOption>, val buildings: List<ClassroomOption>)
data class FreeClassroom(val building: String, val room: String, val seats: String, val floor: String)
data class FreeClassroomGroup(val section: Int, val items: List<FreeClassroom>)
data class ClassroomUseResult(val rooms: List<ClassroomUse>, val date: String, val week: Int, val sectionCount: Int)
data class ClassroomUse(
    val room: String,
    val code: String,
    val seats: String,
    val type: String,
    val occupied: List<Int>,
    val occupiedText: String,
)

sealed interface TustLoginResult {
    data object Success : TustLoginResult
    data class NeedMfa(val typeName: String, val userId: String) : TustLoginResult
    data class NeedCaptcha(val message: String) : TustLoginResult
    data class Failure(val message: String, val status: String) : TustLoginResult
}
