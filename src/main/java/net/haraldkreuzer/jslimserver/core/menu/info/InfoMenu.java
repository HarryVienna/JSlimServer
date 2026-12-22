package net.haraldkreuzer.jslimserver.core.menu.info;

import net.haraldkreuzer.jslimserver.core.menu.DisplayEntry;
import net.haraldkreuzer.jslimserver.core.menu.MenuText;
import net.haraldkreuzer.jslimserver.core.menu.MenuContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.BiFunction;
import java.util.function.Predicate;

/**
 * A menu put together from providers, each placed after, before or into another (Perl: Slim::Menu::Base with
 * registerInfoProvider, the ordering of top/middle/bottom and menu()). Plugins add providers here later.
 *
 * @param <S> what the menu is about (a music folder, a track …; Void for the system information)
 */
public abstract class InfoMenu<S> {

    private static final Logger LOGGER = LoggerFactory.getLogger(InfoMenu.class);

    /**
     * A provider of entries (Perl: the %details of registerInfoProvider): placed after / before / isa another, or
     * as a child of parent; actionEntries: only for clients that offer actions as entries (Perl: menuMode => 1).
     * items returns its entries, empty for none.
     */
    public record Provider<S>(String name, String after, String before, String isa, String parent, boolean actionEntries,
                              BiFunction<MenuContext, S, List<DisplayEntry>> items) {

        /** a provider placed after another one */
        public static <S> Provider<S> after(String name, String after, BiFunction<MenuContext, S, List<DisplayEntry>> items) {
            return new Provider<>(name, after, null, null, null, false, items);
        }

        /** the same only for clients that offer actions as entries (Perl: menuMode => 1) */
        public Provider<S> onlyAsActionEntries() {
            return new Provider<>(name, after, before, isa, parent, true, items);
        }
    }

    /**
     * Perl: $infoProvider{$class->name} and $infoOrdering{$class->name} — replaced as a whole when a provider comes or
     * goes, the order built then: a menu asked for by many threads at once reads a finished one (Perl builds it at the
     * first menu())
     */
    private record Registry<S>(Map<String, Provider<S>> providers, List<Provider<S>> ordering) {
    }

    private final AtomicReference<Registry<S>> registry = new AtomicReference<>(new Registry<>(Map.of(), List.of()));

    protected InfoMenu() {
        register(new Provider<>("top", null, null, "", null, false, null));
        register(new Provider<>("middle", null, null, "", null, false, null));
        register(new Provider<>("bottom", null, null, "", null, false, null));
    }

    /** the string token of the menu's title (Perl: sub name) */
    protected abstract String name();

    /** the title of the menu: its name, or the title of what it is about */
    protected MenuText title(MenuContext context, S subject) {
        return MenuText.token(name());
    }

    /** Perl: registerInfoProvider($name, %details) — without after/before/isa it goes into 'middle' */
    public final void register(Provider<S> provider) {
        if (provider.after() == null && provider.before() == null && provider.isa() == null) {
            provider = new Provider<>(provider.name(), null, null, "middle", provider.parent(), provider.actionEntries(),
                    provider.items());
        }
        Provider<S> added = provider;
        change(providers -> providers.put(added.name(), added));
    }

    /** Perl: deregisterInfoProvider($name) */
    public final void deregister(String name) {
        change(providers -> providers.remove(name));
    }

    private void change(Consumer<Map<String, Provider<S>>> change) {
        registry.updateAndGet(now -> {
            Map<String, Provider<S>> providers = new LinkedHashMap<>(now.providers());
            change.accept(providers);
            return new Registry<>(Collections.unmodifiableMap(providers), new Ordering<>(providers).build());
        });
    }

    /** Perl: menu($client, $tags) — the entries of all providers in their order */
    public DisplayEntry.Folder menu(MenuContext context, S subject) {
        List<Provider<S>> order = registry.get().ordering();
        List<DisplayEntry> items = new ArrayList<>();

        for (Provider<S> ref : order) {
            if (ref.parent() != null) continue;

            addItems(context, subject, ref, items);

            List<Provider<S>> children = order.stream()
                    .filter(c -> c.parent() != null && c.parent().equals(ref.name())).toList();

            if (!children.isEmpty() && !items.isEmpty()) {
                // Perl: the children become the items of the last entry
                List<DisplayEntry> subitems = new ArrayList<>();
                for (Provider<S> child : children) addItems(context, subject, child, subitems);
                DisplayEntry last = items.removeLast();
                items.add(last instanceof DisplayEntry.Folder f ? f.withItems(subitems)
                        : new DisplayEntry.Folder(last.title(), subitems));
            }
        }

        return new DisplayEntry.Folder(title(context, subject), items);
    }

    /** Perl: addItem($client, $ref, $tags, $items) — a failing provider is left out */
    private static <S> void addItems(MenuContext context, S subject, Provider<S> ref, List<DisplayEntry> items) {
        if (ref.items() == null) return;
        if (ref.actionEntries() && !context.actionEntries()) return;
        try {
            items.addAll(ref.items().apply(context, subject));
        } catch (RuntimeException e) {
            LOGGER.error("Menu item \"{}\" failed: {}", ref.name(), e.getMessage(), e);
        }
    }

    /** Perl: getInfoOrdering — the order of the providers: top, middle, bottom, each with what is placed at it */
    private record Ordering<S>(Map<String, Provider<S>> providers, List<Provider<S>> ordering) {

        Ordering(Map<String, Provider<S>> providers) {
            this(providers, new ArrayList<>());
        }

        List<Provider<S>> build() {
            generateOrderingItem("top", null);
            generateOrderingItem("middle", null);
            generateOrderingItem("bottom", null);
            return List.copyOf(ordering);
        }

        /** Perl: generateInfoOrderingItem($name, $previous) */
        private void generateOrderingItem(String name, String previous) {
            if (previous != null) {
                for (String item : sortedNames(p -> previous.equals(p.after()) && name.equals(p.before()))) {
                    generateOrderingItem(item, previous);
                }
            }

            for (String item : sortedNames(p -> p.after() == null && name.equals(p.before()))) {
                generateOrderingItem(item, previous);
            }

            Provider<S> self = providers.get(name);
            if (self != null) ordering.add(self);

            for (String item : sortedNames(p -> name.equals(p.isa()))) {
                generateOrderingItem(item, null);
            }

            for (String item : sortedNames(p -> name.equals(p.after()) && p.before() == null)) {
                generateOrderingItem(item, name);
            }
        }

        /** Perl: sort { $a cmp $b } grep { … } keys %{ $infoProvider{$class->name} } */
        private List<String> sortedNames(Predicate<Provider<S>> filter) {
            return providers.values().stream().filter(filter).map(Provider::name).sorted().toList();
        }
    }
}
