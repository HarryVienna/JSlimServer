package net.haraldkreuzer.jslimserver.control.settings;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The path to one component in nested records, like {@code browse.newMusicLimit} in the server settings — resolved
 * once over the record components; a value is set by building the records along the path anew.
 */
final class RecordPath<T extends Record> {

    private final String path;
    /** the component at each step and the canonical constructor of the record that holds it */
    private final List<RecordComponent> steps;
    private final List<Constructor<?>> constructors;

    private RecordPath(String path, List<RecordComponent> steps, List<Constructor<?>> constructors) {
        this.path = path;
        this.steps = steps;
        this.constructors = constructors;
    }

    /** @throws IllegalArgumentException for a name the records do not have */
    static <T extends Record> RecordPath<T> of(Class<T> type, String path) {
        List<RecordComponent> steps = new ArrayList<>();
        List<Constructor<?>> constructors = new ArrayList<>();
        Class<?> holder = type;
        for (String name : path.split("\\.")) {
            if (!holder.isRecord())
                throw new IllegalArgumentException(path + ": " + holder.getSimpleName() + " is not a record");
            RecordComponent[] components = holder.getRecordComponents();
            RecordComponent step = Arrays.stream(components).filter(c -> c.getName().equals(name)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(path + ": no component " + name));
            try {
                constructors.add(holder.getDeclaredConstructor(
                        Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new)));
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException("a record without its canonical constructor: " + holder, e);
            }
            steps.add(step);
            holder = step.getType();
        }
        return new RecordPath<>(path, List.copyOf(steps), List.copyOf(constructors));
    }

    /** The declared type of the component, with its type arguments ({@code Optional<Path>}) */
    Type type() {
        return steps.getLast().getGenericType();
    }

    Object get(T root) {
        Object value = root;
        for (RecordComponent step : steps) value = invoke(step.getAccessor(), value);
        return value;
    }

    @SuppressWarnings("unchecked")
    T set(T root, Object value) {
        return (T) set(root, 0, value);
    }

    private Record set(Record holder, int at, Object value) {
        RecordComponent step = steps.get(at);
        Object component = at == steps.size() - 1 ? value
                : set((Record) invoke(step.getAccessor(), holder), at + 1, value);
        RecordComponent[] components = holder.getClass().getRecordComponents();
        Object[] arguments = new Object[components.length];
        for (int i = 0; i < components.length; i++)
            arguments[i] = components[i].getName().equals(step.getName()) ? component
                    : invoke(components[i].getAccessor(), holder);
        try {
            return (Record) constructors.get(at).newInstance(arguments);
        } catch (InvocationTargetException e) {
            throw e.getCause() instanceof RuntimeException cause ? cause : new IllegalStateException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(path, e);
        }
    }

    private Object invoke(Method accessor, Object holder) {
        try {
            return accessor.invoke(holder);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(path, e);
        }
    }
}
