package com.boe.simulator.server.auth;

import com.boe.simulator.server.persistence.model.PersistedUser;
import com.boe.simulator.server.persistence.repository.UserRepository;
import com.boe.simulator.server.persistence.util.PasswordHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthenticationServiceTest {
    @Mock
    private UserRepository userRepository;

    private AuthenticationService authenticationService;

    private static final String TEST_USERNAME = "testUser";
    private static final String TEST_PASSWORD = "testPass";
    private static final String TEST_SESSION_ID = "V3/testUser/S1";
    private static final String TEST_PASSWORD_HASH = PasswordHasher.hash(TEST_PASSWORD);

    @BeforeEach
    void setUp() {
        when(userRepository.count()).thenReturn(1L);
        authenticationService = new AuthenticationService(userRepository);
    }

    @Test
    void authenticate_whenValidCredentialsAndNoActiveSession_returnsAccepted() {
        PersistedUser user = PersistedUser.create(TEST_USERNAME, TEST_PASSWORD_HASH);
        when(userRepository.findByUsername(TEST_USERNAME)).thenReturn(Optional.of(user));

        AuthenticationResult result = authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, TEST_SESSION_ID);

        assertTrue(result.isAccepted());
        assertEquals("Login successful", result.message());
        assertTrue(authenticationService.hasActiveSession(TEST_SESSION_ID));
        assertEquals(1, authenticationService.getActiveSessionCount());
        verify(userRepository).updateLastLogin(TEST_USERNAME);
    }

    @Test
    void authenticate_whenEmptyUsername_returnsRejected() {
        AuthenticationResult result = authenticationService.authenticate("", TEST_PASSWORD, TEST_SESSION_ID);

        assertTrue(result.isRejected());
        assertEquals("Username cannot be empty", result.message());
        assertFalse(authenticationService.hasActiveSession(TEST_SESSION_ID));
    }

    @Test
    void authenticate_whenUnknownUser_returnsRejected() {
        when(userRepository.findByUsername(TEST_USERNAME)).thenReturn(Optional.empty());

        AuthenticationResult result = authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, TEST_SESSION_ID);

        assertTrue(result.isRejected());
        assertEquals("Invalid username or password", result.message());
        assertFalse(authenticationService.hasActiveSession(TEST_SESSION_ID));
    }

    @Test
    void authenticate_whenInactiveUser_returnsRejected() {
        PersistedUser user = PersistedUser.create(TEST_USERNAME, TEST_PASSWORD_HASH).deactivate();
        when(userRepository.findByUsername(TEST_USERNAME)).thenReturn(Optional.of(user));

        AuthenticationResult result = authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, TEST_SESSION_ID);

        assertTrue(result.isRejected());
        assertEquals("User account is inactive", result.message());
        assertFalse(authenticationService.hasActiveSession(TEST_SESSION_ID));
    }

    @Test
    void authenticate_whenIncorrectPassword_returnsRejected() {
        PersistedUser user = PersistedUser.create(TEST_USERNAME, TEST_PASSWORD_HASH);
        when(userRepository.findByUsername(TEST_USERNAME)).thenReturn(Optional.of(user));

        AuthenticationResult result = authenticationService.authenticate(TEST_USERNAME, "wrongPass", TEST_SESSION_ID);

        assertTrue(result.isRejected());
        assertEquals("Invalid username or password", result.message());
        assertFalse(authenticationService.hasActiveSession(TEST_SESSION_ID));
    }

    @Test
    void authenticate_whenTheSessionKeyIsAlreadyActive_returnsSessionInUse() {
        PersistedUser user = PersistedUser.create(TEST_USERNAME, TEST_PASSWORD_HASH);
        when(userRepository.findByUsername(TEST_USERNAME)).thenReturn(Optional.of(user));
        authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, TEST_SESSION_ID);

        AuthenticationResult result = authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, TEST_SESSION_ID);

        assertTrue(result.isSessionInUse());
        assertEquals("Session already active for this SessionSubID", result.message());
        assertTrue(authenticationService.hasActiveSession(TEST_SESSION_ID));
        assertEquals(1, authenticationService.getActiveSessionCount());
    }

    @Test
    void authenticate_sameUserOnAnotherSubIdOrDialect_holdsASessionEach() {
        PersistedUser user = PersistedUser.create(TEST_USERNAME, TEST_PASSWORD_HASH);
        when(userRepository.findByUsername(TEST_USERNAME)).thenReturn(Optional.of(user));

        assertTrue(authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, TEST_SESSION_ID).isAccepted());
        assertTrue(authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, "V3/testUser/S2").isAccepted());
        assertTrue(authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, "V2/testUser/S1").isAccepted());

        assertEquals(3, authenticationService.getActiveSessionCount());
        authenticationService.endSession("V2/testUser/S1");
        assertTrue(authenticationService.hasActiveSession(TEST_SESSION_ID), "Ending one session leaves the others");
    }

    @Test
    void verifyCredentials_acceptsDuringAnActiveSession_withoutTakingOne() {
        PersistedUser user = PersistedUser.create(TEST_USERNAME, TEST_PASSWORD_HASH);
        when(userRepository.findByUsername(TEST_USERNAME)).thenReturn(Optional.of(user));
        authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, TEST_SESSION_ID);

        assertTrue(authenticationService.verifyCredentials(TEST_USERNAME, TEST_PASSWORD).isAccepted());
        assertTrue(authenticationService.verifyCredentials(TEST_USERNAME, "wrong").isRejected());
        assertEquals(1, authenticationService.getActiveSessionCount());
        verify(userRepository, times(1)).updateLastLogin(TEST_USERNAME);
    }

    @Test
    void createUser_successfullyCreatesAndSavesUser() {
        String newUsername = "newUser";
        String newPassword = "newPass";
        when(userRepository.count()).thenReturn(0L);
        authenticationService = new AuthenticationService(userRepository);

        authenticationService.createUser(newUsername, newPassword);

        ArgumentCaptor<PersistedUser> userCaptor = ArgumentCaptor.forClass(PersistedUser.class);
        verify(userRepository, atLeastOnce()).save(userCaptor.capture());
        PersistedUser capturedUser = userCaptor.getValue();
        assertEquals(newUsername, capturedUser.username());
        assertTrue(PasswordHasher.verify(newPassword, capturedUser.passwordHash()));
    }

    @Test
    void endSession_whenSessionExists_removesSession() {
        PersistedUser user = PersistedUser.create(TEST_USERNAME, TEST_PASSWORD_HASH);
        when(userRepository.findByUsername(TEST_USERNAME)).thenReturn(Optional.of(user));
        authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, TEST_SESSION_ID);

        authenticationService.endSession(TEST_SESSION_ID);

        assertFalse(authenticationService.hasActiveSession(TEST_SESSION_ID));
        assertEquals(0, authenticationService.getActiveSessionCount());
    }

    @Test
    void endSession_whenSessionDoesNotExist_doesNothing() {
        authenticationService.endSession(TEST_SESSION_ID);

        assertFalse(authenticationService.hasActiveSession(TEST_SESSION_ID));
        assertEquals(0, authenticationService.getActiveSessionCount());
        verify(userRepository, never()).updateLastLogin(anyString());
    }

    @Test
    void hasActiveSession_returnsTrue_whenSessionIsActive() {
        PersistedUser user = PersistedUser.create(TEST_USERNAME, TEST_PASSWORD_HASH);
        when(userRepository.findByUsername(TEST_USERNAME)).thenReturn(Optional.of(user));
        authenticationService.authenticate(TEST_USERNAME, TEST_PASSWORD, TEST_SESSION_ID);

        assertTrue(authenticationService.hasActiveSession(TEST_SESSION_ID));
    }

    @Test
    void hasActiveSession_returnsFalse_whenSessionIsNotActive() {
        assertFalse(authenticationService.hasActiveSession(TEST_SESSION_ID));
    }
}