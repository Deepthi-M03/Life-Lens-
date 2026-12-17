package com.lifelens.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DaoTest {

    private lateinit var db: LifeLensDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            LifeLensDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `upsert replaces the policy for the same package`() = runTest {
        val dao = db.appPolicyDao()
        assertNull(dao.get("com.example.a"))

        dao.upsert(AppPolicyEntity("com.example.a", restricted = true, updatedAtMillis = 1))
        dao.upsert(AppPolicyEntity("com.example.a", restricted = false, updatedAtMillis = 2))

        assertEquals(AppPolicyEntity("com.example.a", restricted = false, updatedAtMillis = 2), dao.get("com.example.a"))
        assertEquals(emptyList<AppPolicyEntity>(), dao.restricted())
    }

    @Test
    fun `restricted returns only restricted packages`() = runTest {
        val dao = db.appPolicyDao()
        dao.upsert(AppPolicyEntity("com.example.a", restricted = true, updatedAtMillis = 1))
        dao.upsert(AppPolicyEntity("com.example.b", restricted = false, updatedAtMillis = 1))

        assertEquals(listOf("com.example.a"), dao.restricted().map { it.packageName })
    }

    @Test
    fun `audit log is newest first and limited`() = runTest {
        val dao = db.auditLogDao()
        dao.insert(AuditLogEntity(timestampMillis = 10, action = "SUSPEND", packageName = "a", outcome = "APPLIED", detail = null))
        dao.insert(AuditLogEntity(timestampMillis = 30, action = "SUSPEND", packageName = "b", outcome = "APPLIED", detail = null))
        dao.insert(AuditLogEntity(timestampMillis = 20, action = "UNSUSPEND", packageName = "c", outcome = "APPLIED", detail = null))

        dao.observeRecent(limit = 2).test {
            assertEquals(listOf("b", "c"), awaitItem().map { it.packageName })
            cancelAndIgnoreRemainingEvents()
        }
    }
}
