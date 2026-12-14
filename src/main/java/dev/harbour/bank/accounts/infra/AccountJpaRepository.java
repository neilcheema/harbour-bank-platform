package dev.harbour.bank.accounts.infra;

import dev.harbour.bank.accounts.domain.Account;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Spring Data repository for accounts; see {@code CustomerJpaRepository} for how these work. */
interface AccountJpaRepository extends JpaRepository<Account, UUID> {

    List<Account> findByCustomerIdOrderByCreatedAtAscAccountNumberAsc(UUID customerId);

    List<Account> findAllByOrderByCreatedAtAscAccountNumberAsc();

    // PESSIMISTIC_WRITE becomes "select ... for update" in PostgreSQL: the row stays locked until the
    // transaction commits or rolls back. (C# comparison: EF Core has no built-in equivalent; you would
    // write FromSql with UPDLOCK in SQL Server.)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id in :ids order by a.id")
    List<Account> findAllByIdForUpdate(@Param("ids") Collection<UUID> ids);
}
