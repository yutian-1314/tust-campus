package com.schedule.tust

import android.app.Application
import com.schedule.tust.data.TustRepository

class TimetableApp : Application() {
    val repository: TustRepository by lazy { TustRepository(this) }
}
