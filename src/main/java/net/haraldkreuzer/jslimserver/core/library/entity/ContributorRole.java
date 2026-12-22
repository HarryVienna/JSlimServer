package net.haraldkreuzer.jslimserver.core.library.entity;

import java.util.Arrays;
import java.util.List;

/**
 * Contributor role constants matching Slim::Schema::Contributor in the original LMS Perl code.
 */
public enum ContributorRole {

    ARTIST(1),
    COMPOSER(2),
    CONDUCTOR(3),
    BAND(4),
    ALBUMARTIST(5),
    TRACKARTIST(6);

    private final int id;

    ContributorRole(int id) {
        this.id = id;
    }

    public int getId() {
        return id;
    }

    /** Perl: Slim::Schema::Contributor contributorRoles — sort keys %contributorToRoleMap */
    public static List<String> contributorRoles() {
        return Arrays.stream(values()).map(Enum::name).sorted().toList();
    }

    /** Perl: Slim::Schema::Contributor typeToRole — $contributorToRoleMap{$_[1]} || $_[1] */
    public static int typeToRole(String type) {
        for (ContributorRole role : values()) {
            if (role.name().equals(type)) return role.id;
        }
        // Perl: || $_[1] — a numeric role id is passed through
        return Integer.parseInt(type.trim());
    }

    /** Perl: Slim::Schema::Contributor roleToType — role name for a role id, null if unknown */
    public static String roleToType(String roleId) {
        for (ContributorRole role : values()) {
            if (String.valueOf(role.id).equals(roleId)) return role.name();
        }
        return null;
    }

    public static ContributorRole fromId(int id) {
        for (ContributorRole role : values()) {
            if (role.id == id) {
                return role;
            }
        }
        throw new IllegalArgumentException("Unknown ContributorRole id: " + id);
    }
}
