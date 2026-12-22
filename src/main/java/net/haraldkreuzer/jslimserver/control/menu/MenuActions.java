package net.haraldkreuzer.jslimserver.control.menu;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Perl: the actions of a feed or of an item that XMLBrowser reads — {info => {command, fixedParams, variables},
 * items, play, …, commonVariables, allAvailableActionsDefined}. The actions by name, the variables every action
 * without its own takes (commonVariables), and whether the actions named are all there are (then XMLBrowser adds no
 * defaults). Jive's JSON comes from JiveSupport.makeAction.
 */
record MenuActions(Map<Name, Action> byName, List<Variable> commonVariables, boolean allDefined) {

    MenuActions {
        byName = Collections.unmodifiableMap(byName.isEmpty() ? new EnumMap<>(Name.class) : new EnumMap<>(byName));
        commonVariables = commonVariables == null ? null : List.copyOf(commonVariables);
    }

    /** The actions XMLBrowser reads; Perl's remove is only read by the web UI of the LMS */
    enum Name {
        INFO, ITEMS, PLAY, ADD, INSERT, PLAYALL, ADDALL;

        /** The name as Perl spells it (and the itemsParams of its variables: playallParams) */
        String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Perl: a pair of variables — the param of the command and the key of the item that gives its value */
    record Variable(String param, String field) {
    }

    /**
     * Perl: {command, fixedParams, variables} — without command the action is 'none' (an entry without it); variables
     * null: the commonVariables of the actions.
     */
    record Action(List<String> command, Map<String, Object> fixedParams, List<Variable> variables) {

        /** Perl: {command => []} */
        static final Action NONE = new Action(List.of(), Map.of(), null);

        Action {
            command = List.copyOf(command);
            // Perl: a hash keeps undef values, Map.copyOf does not
            fixedParams = Collections.unmodifiableMap(new LinkedHashMap<>(fixedParams));
            variables = variables == null ? null : List.copyOf(variables);
        }

        static Action of(List<String> command, Map<String, Object> fixedParams) {
            return new Action(command, fixedParams, null);
        }

        /** The action with its own variables (none: an empty list, which Perl takes as true too) */
        Action taking(Variable... variables) {
            return new Action(command, fixedParams, List.of(variables));
        }

        boolean none() {
            return command.isEmpty();
        }
    }

    /** Actions that are all there are (Perl: allAvailableActionsDefined), with the commonVariables given */
    static Builder all(Variable... commonVariables) {
        return new Builder(true, commonVariables.length == 0 ? null : List.of(commonVariables));
    }

    /** Actions XMLBrowser completes with its defaults */
    static Builder some() {
        return new Builder(false, null);
    }

    Optional<Action> get(Name name) {
        return Optional.ofNullable(byName.get(name));
    }

    /** Perl: findAction / _makePlayAction — the action with its variables, else the commonVariables, else none */
    Optional<Action> find(Name name) {
        return get(name).map(a -> a.variables() != null ? a
                : a.taking(commonVariables != null ? commonVariables.toArray(Variable[]::new) : new Variable[0]));
    }

    /** The actions as Perl's hash: what the CLI shows of an entry of a folder (Perl: _bmf, its itemActions) */
    Map<String, Object> perl() {
        Map<String, Object> perl = new LinkedHashMap<>();
        if (allDefined) perl.put("allAvailableActionsDefined", 1);
        if (commonVariables != null) perl.put("commonVariables", flat(commonVariables));
        byName.forEach((name, action) -> {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("command", action.command());
            if (!action.fixedParams().isEmpty()) a.put("fixedParams", action.fixedParams());
            if (action.variables() != null) a.put("variables", flat(action.variables()));
            perl.put(name.key(), a);
        });
        return perl;
    }

    private static List<String> flat(List<Variable> variables) {
        return variables.stream().flatMap(v -> Stream.of(v.param(), v.field())).toList();
    }

    static final class Builder {
        private final boolean allDefined;
        private final List<Variable> commonVariables;
        private final Map<Name, Action> byName = new EnumMap<>(Name.class);

        private Builder(boolean allDefined, List<Variable> commonVariables) {
            this.allDefined = allDefined;
            this.commonVariables = commonVariables;
        }

        Builder with(Name name, Action action) {
            byName.put(name, action);
            return this;
        }

        MenuActions build() {
            return new MenuActions(byName, commonVariables, allDefined);
        }
    }
}
