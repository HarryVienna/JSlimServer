package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.MetaInformation;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MetaInformationRepository extends JpaRepository<MetaInformation, String> {
}
