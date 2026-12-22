package net.haraldkreuzer.jslimserver.core.library.repository;

import net.haraldkreuzer.jslimserver.core.library.entity.Comment;
import net.haraldkreuzer.jslimserver.core.library.entity.Track;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;

/** The comments of the tracks (Perl: the table comments, Slim::Schema _createComments) */
public interface CommentRepository extends JpaRepository<Comment, Long> {

    @Modifying
    void deleteByTrack(Track track);
}
