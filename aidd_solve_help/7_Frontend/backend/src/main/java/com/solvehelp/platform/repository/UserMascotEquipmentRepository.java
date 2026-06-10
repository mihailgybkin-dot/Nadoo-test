package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.UserMascotEquipment;
import com.solvehelp.platform.domain.MascotEquipmentPk;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface UserMascotEquipmentRepository extends JpaRepository<UserMascotEquipment, MascotEquipmentPk> {

    List<UserMascotEquipment> findByUserId(UUID userId);
}
