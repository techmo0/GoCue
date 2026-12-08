package ru.gocue.app

import android.app.Application
import androidx.room.Room

class GoCueApplication : Application() {
    val database by lazy {
        Room.databaseBuilder(this, TaskDatabase::class.java, "gocue.db")
            .addMigrations(TaskDatabase.FROM_PROTOTYPE)
            .build()
    }

    val repository by lazy { GoCueRepository(database) }

    override fun onCreate() {
        super.onCreate()
        VisitMonitoring.observe(this)
    }
}
