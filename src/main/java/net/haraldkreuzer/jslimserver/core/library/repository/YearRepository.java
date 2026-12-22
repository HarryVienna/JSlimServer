package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.Year;
import org.springframework.data.jpa.repository.JpaRepository;

public interface YearRepository extends JpaRepository<Year, Integer>, YearRepositoryCustom {
}
