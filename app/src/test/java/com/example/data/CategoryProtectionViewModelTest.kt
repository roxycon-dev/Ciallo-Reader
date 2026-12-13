package com.example.data

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CategoryProtectionViewModelTest {
    @Test
    fun removingProtectionRequiresCurrentPinEvenAfterTemporaryUnlock() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val instance = AppDatabase::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }
        Dispatchers.setMain(UnconfinedTestDispatcher())
        instance.set(null, db)
        var vm: MainViewModel? = null
        try {
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            val viewModel = MainViewModel(app).also { vm = it }
            val dao = db.bookDao()
            dao.insertCategory(CategoryEntity(name = "Synthetic locked category", isProtected = true))
            val id = checkNotNull(dao.getCategoryByName("Synthetic locked category")).id
            assertFalse(viewModel.removeCategoryProtection(id, "135790"))
            assertTrue(viewModel.enablePrivacyMode("135790"))

            viewModel.setFavoritesProtected(true)
            assertFalse(viewModel.unlockFavorites("246801"))
            assertFalse(viewModel.favoritesUnlocked.value)
            assertTrue(viewModel.unlockFavorites("135790"))
            assertTrue(viewModel.favoritesUnlocked.value)
            viewModel.setFavoritesProtected(false)
            assertFalse(viewModel.favoritesUnlocked.value)

            assertTrue(viewModel.unlockCategory(id, "135790"))
            assertFalse(viewModel.removeCategoryProtection(id, "246801"))
            assertTrue(checkNotNull(dao.getCategoryById(id)).isProtected)
            assertTrue(id in viewModel.unlockedCategoryIds.value)

            assertTrue(viewModel.removeCategoryProtection(id, "135790"))
            assertFalse(checkNotNull(dao.getCategoryById(id)).isProtected)
            assertFalse(id in viewModel.unlockedCategoryIds.value)
        } finally {
            vm?.viewModelScope?.coroutineContext?.get(Job)?.cancelAndJoin()
            db.close()
            instance.set(null, null)
            Dispatchers.resetMain()
        }
    }
}
