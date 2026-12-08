package eu.elraro.babytracker.ui

import eu.elraro.babytracker.R
import eu.elraro.babytracker.data.remote.ApiError
import eu.elraro.babytracker.data.remote.FamilyDeviceDto
import eu.elraro.babytracker.ui.settings.AccountViewModel
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountViewModelTest {
    private fun device(
        id: String,
        lastSeen: String,
        revoked: String? = null,
    ) = FamilyDeviceDto(id, "user", "Phone $id", "android", "1", "2026-09-01T00:00:00Z", lastSeen, revoked)

    @Test
    fun `this phone comes first, then the most recently seen, without revoked devices`() {
        val rows =
            AccountViewModel.rows(
                listOf(
                    device("a", "2026-10-01T00:00:00Z"),
                    device("b", "2026-10-05T00:00:00Z"),
                    device("me", "2026-09-01T00:00:00Z"),
                    device("gone", "2026-10-07T00:00:00Z", revoked = "2026-10-07T01:00:00Z"),
                ),
                current = "me",
            )
        assertEquals(listOf("me", "b", "a"), rows.map { it.id })
        assertEquals(listOf(true, false, false), rows.map { it.isThisPhone })
    }

    @Test
    fun `password errors say what to fix`() {
        assertEquals(
            R.string.error_current_password,
            AccountViewModel.passwordError(ApiError.Server(401, "invalid_credentials")),
        )
        assertEquals(
            R.string.error_password_length,
            AccountViewModel.passwordError(ApiError.Server(400, "validation_failed", mapOf("new_password" to "x"))),
        )
        assertEquals(R.string.error_network, AccountViewModel.passwordError(ApiError.Network))
    }
}
