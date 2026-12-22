package dev.harbour.bank.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.accounts.api.AccountDirectory;
import dev.harbour.bank.accounts.api.AccountView;
import dev.harbour.bank.shared.error.NotFoundException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The BOLA rules, tested without Spring or a database: the caller, the "who is this login" lookup and the
 * "who owns this account" lookup are all small fakes. The same rules run through HTTP and PostgreSQL in
 * {@code BolaEndToEndTest}.
 */
class OwnershipGuardTest {

    private final UUID aliceCustomer = UUID.randomUUID();
    private final UUID bobCustomer = UUID.randomUUID();
    private final UUID aliceAccount = UUID.randomUUID();
    private final UUID bobAccount = UUID.randomUUID();

    private final Map<String, UUID> logins = new HashMap<>(Map.of("alice-sub", aliceCustomer, "bob-sub", bobCustomer));
    private final Map<UUID, UUID> accountOwners =
            new HashMap<>(Map.of(aliceAccount, aliceCustomer, bobAccount, bobCustomer));

    private final AccountDirectory accounts = new AccountDirectory() {
        @Override
        public List<AccountView> lockForPosting(Collection<UUID> accountIds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<UUID> findOwner(UUID accountId) {
            return Optional.ofNullable(accountOwners.get(accountId));
        }
    };

    private OwnershipGuard guardFor(String subject, String... roles) {
        Caller caller = new Caller(subject, subject, Set.of(roles));
        return new OwnershipGuard(() -> caller, id -> Optional.ofNullable(logins.get(id)), accounts);
    }

    private final OwnershipGuard alice = guardFor("alice-sub", "CUSTOMER");

    // ---- accounts

    @Test
    void aCustomerReachesTheirOwnAccount() {
        assertThatCode(() -> alice.requireAccountAccess(aliceAccount)).doesNotThrowAnyException();
    }

    @Test
    void aCustomerCannotReachSomeoneElsesAccountAndItLooksLikeItDoesNotExist() {
        assertThatThrownBy(() -> alice.requireAccountAccess(bobAccount)).isInstanceOf(NotFoundException.class);

        // Same exception type and same shape of message as an id that is not there at all.
        UUID nobody = UUID.randomUUID();
        Throwable foreign = org.assertj.core.api.Assertions.catchThrowable(() -> alice.requireAccountAccess(bobAccount));
        Throwable missing = org.assertj.core.api.Assertions.catchThrowable(() -> alice.requireAccountAccess(nobody));
        assertThat(foreign.getMessage()).isEqualTo("Account not found: " + bobAccount);
        assertThat(missing.getMessage()).isEqualTo("Account not found: " + nobody);
    }

    @Test
    void aLoginWithoutAProfileOwnsNothing() {
        OwnershipGuard stranger = guardFor("new-user-sub", "CUSTOMER");

        assertThatThrownBy(() -> stranger.requireAccountAccess(aliceAccount)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> stranger.requireCustomerAccess(aliceCustomer)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void anAccountThatDoesNotExistIsNotFoundEvenForItsWouldBeOwner() {
        assertThatThrownBy(() -> alice.requireAccountAccess(UUID.randomUUID())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void staffMayReachAnyAccount() {
        assertThatCode(() -> guardFor("aud-sub", "AUDITOR").requireAccountAccess(bobAccount)).doesNotThrowAnyException();
        assertThatCode(() -> guardFor("adm-sub", "ADMIN").requireAccountAccess(aliceAccount)).doesNotThrowAnyException();
    }

    // ---- customers

    @Test
    void aCustomerReachesOnlyTheirOwnProfile() {
        assertThatCode(() -> alice.requireCustomerAccess(aliceCustomer)).doesNotThrowAnyException();
        assertThatThrownBy(() -> alice.requireCustomerAccess(bobCustomer)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void staffMayReachAnyProfile() {
        assertThatCode(() -> guardFor("aud-sub", "AUDITOR").requireCustomerAccess(bobCustomer)).doesNotThrowAnyException();
    }

    // ---- spending

    @Test
    void moneyMayOnlyLeaveAnAccountItsOwnerOwns() {
        assertThatCode(() -> alice.requireOwnsAccount(aliceAccount)).doesNotThrowAnyException();
        assertThatThrownBy(() -> alice.requireOwnsAccount(bobAccount)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void staffAreNotOwnersSoTheyCannotSpendEither() {
        assertThatThrownBy(() -> guardFor("adm-sub", "ADMIN").requireOwnsAccount(aliceAccount))
                .isInstanceOf(NotFoundException.class);
    }

    // ---- transfers

    @Test
    void aTransferIsVisibleToBothSides() {
        UUID transfer = UUID.randomUUID();

        assertThatCode(() -> alice.requireTransferAccess(transfer, aliceAccount, bobAccount)).doesNotThrowAnyException();
        assertThatCode(() -> guardFor("bob-sub", "CUSTOMER").requireTransferAccess(transfer, aliceAccount, bobAccount))
                .doesNotThrowAnyException();
    }

    @Test
    void aTransferBetweenOtherPeopleIsNotFound() {
        UUID carolAccount = UUID.randomUUID();
        accountOwners.put(carolAccount, UUID.randomUUID());

        assertThatThrownBy(() -> alice.requireTransferAccess(UUID.randomUUID(), bobAccount, carolAccount))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void staffMaySeeAnyTransfer() {
        assertThatCode(() -> guardFor("aud-sub", "AUDITOR")
                        .requireTransferAccess(UUID.randomUUID(), bobAccount, aliceAccount))
                .doesNotThrowAnyException();
    }

    // ---- list scope

    @Test
    void aCustomerAlwaysListsTheirOwnAccounts() {
        assertThat(alice.resolveListScope(null)).isEqualTo(aliceCustomer);
        assertThat(alice.resolveListScope(aliceCustomer)).isEqualTo(aliceCustomer);
    }

    @Test
    void aCustomerAskingForSomeoneElsesListGetsNotFound() {
        assertThatThrownBy(() -> alice.resolveListScope(bobCustomer)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aCustomerWithoutAProfileHasNoListScope() {
        assertThatThrownBy(() -> guardFor("new-user-sub", "CUSTOMER").resolveListScope(null))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void staffChooseTheScopeAndNullMeansEveryone() {
        OwnershipGuard auditor = guardFor("aud-sub", "AUDITOR");

        assertThat(auditor.resolveListScope(null)).isNull();
        assertThat(auditor.resolveListScope(bobCustomer)).isEqualTo(bobCustomer);
    }
}
