package com.supportticket.api.user.repository;

import com.supportticket.api.user.entity.User;
import jakarta.persistence.LockModeType;

import com.supportticket.api.user.entity.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long>, JpaSpecificationExecutor<User> {
    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    boolean existsByRole(Role role);

    @Query(value = "SELECT set_config('lock_timeout', '5s', true)", nativeQuery = true)
    String setLocalLockTimeout();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :id")
    Optional<User> lockById(@Param("id") Long id);

    default Optional<User> findByIdForUpdate(Long id) {
        setLocalLockTimeout();
        return lockById(id);
    }

}
