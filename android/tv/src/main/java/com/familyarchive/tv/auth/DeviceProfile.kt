package com.familyarchive.tv.auth

import android.content.Context
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.ROLE_GUEST
import com.familyarchive.tv.browse.Crumb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Role { Family, Guest }

/** What the paired token may see: Browse starts at [rootFolderId]; [rootName] labels the root crumb. */
data class DeviceProfile(val role: Role, val rootFolderId: Long, val rootName: String) {
    val rootCrumb: Crumb get() = Crumb(rootFolderId, rootName)
    val isGuest: Boolean get() = role == Role.Guest
}

const val FAMILY_ROOT_NAME = "Home"

/** The cached [DeviceProfile] of the stored token; cleared together with the token. */
interface ProfileStore {
    val profile: DeviceProfile?
    fun save(profile: DeviceProfile)
    fun clear()
}

class InMemoryProfileStore : ProfileStore {
    @Volatile override var profile: DeviceProfile? = null
        private set

    override fun save(profile: DeviceProfile) {
        this.profile = profile
    }

    override fun clear() {
        profile = null
    }
}

/** Not secret (a role and a folder id), so plain preferences are enough. */
class SharedPrefsProfileStore(context: Context) : ProfileStore {
    private val prefs = context.getSharedPreferences("device_profile", Context.MODE_PRIVATE)

    override val profile: DeviceProfile?
        get() {
            val role = prefs.getString("role", null)?.let { name -> Role.entries.find { it.name == name } } ?: return null
            val root = prefs.getLong("root_folder_id", -1).takeIf { it > 0 } ?: return null
            val name = prefs.getString("root_name", null) ?: return null
            return DeviceProfile(role, root, name)
        }

    override fun save(profile: DeviceProfile) {
        prefs.edit()
            .putString("role", profile.role.name)
            .putLong("root_folder_id", profile.rootFolderId)
            .putString("root_name", profile.rootName)
            .commit()
    }

    override fun clear() {
        prefs.edit().clear().commit()
    }
}

/** The signed-in token's profile: [current] starts from the cache and is refreshed by [refresh]. */
class DeviceProfiles(private val api: ArchiveApi, private val store: ProfileStore) {
    private val _current = MutableStateFlow(store.profile)
    val current: StateFlow<DeviceProfile?> = _current.asStateFlow()

    /**
     * Asks the server (`/auth/me`, plus the guest root's name) and caches the answer. When the server
     * can't be reached the cached profile is used; with no cache the failure is thrown.
     */
    suspend fun refresh(): DeviceProfile {
        val profile = try {
            fetch().also(store::save)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            store.profile ?: throw e
        }
        _current.value = profile
        return profile
    }

    private suspend fun fetch(): DeviceProfile {
        val me = api.me()
        return if (me.role == ROLE_GUEST) {
            DeviceProfile(Role.Guest, me.rootFolderId, api.getFolder(me.rootFolderId).folder.name)
        } else {
            DeviceProfile(Role.Family, me.rootFolderId, FAMILY_ROOT_NAME)
        }
    }
}
