package net.haraldkreuzer.jslimserver.control.dispatch;

import lombok.Getter;
import lombok.Setter;

import java.util.Objects;

@Getter
@Setter
public class Operation {

    private String command;
    private String subCommand;
    private String subSubCommand;
    private Boolean isQuery;

    public Operation(String command, String subCommand, String subSubCommand, Boolean isQuery) {
        this.command = command;
        this.subCommand = subCommand;
        this.subSubCommand = subSubCommand;
        this.isQuery = isQuery;
    }

    public static Operation of(String command, String subCommand, String subSubCommand, Boolean isQuery) {
        return new Operation(command, subCommand, subSubCommand,isQuery);
    }

    public static Operation of(String command, String subCommand, Boolean isQuery) {
        return new Operation(command, subCommand, null, isQuery);
    }

    public static Operation of(String command, Boolean isQuery) {
        return new Operation(command, null, null, isQuery);
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        Operation operation1 = (Operation) o;
        return Objects.equals(command, operation1.command) && Objects.equals(subCommand, operation1.subCommand) && Objects.equals(subSubCommand, operation1.subSubCommand) && Objects.equals(isQuery, operation1.isQuery);
    }

    @Override
    public int hashCode() {
        return Objects.hash(command, subCommand, subSubCommand, isQuery);
    }
}
