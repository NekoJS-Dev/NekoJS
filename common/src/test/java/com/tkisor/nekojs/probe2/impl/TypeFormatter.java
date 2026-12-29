package com.tkisor.nekojs.probe2.impl;

import com.tkisor.nekojs.probe2.ir.type.*;
import org.jetbrains.annotations.Nullable;

import java.util.StringJoiner;

public abstract class TypeFormatter {

    public static String format(@Nullable Type type, FormatAs as) {
        if (type == null) {
            return "?";
        } else if (type instanceof ClassType classType) {
            return classType.clazz.getName();
        } else if (type instanceof ArrayType array) {
            return format(array.component, as) + "[]";
        } else if (type instanceof ParamType param) {
            return format(param.base, as) + joinOrEmpty(param.params, as, ", ", "<", ">");
        } else if (type instanceof WildType wild) {
            if (!wild.lowerBounds.isEmpty()) {
                return "? super " + joinOrEmpty(wild.lowerBounds, as, " & ", "(", ")");
            }
            return "? extends " + joinOrEmpty(wild.upperBounds, as, " & ", "(", ")");
        } else if (type instanceof VariableType variable) {
            if (as == FormatAs.DECLARATION) {
                return variable.symbol + " extends " + joinOrEmpty(variable.bounds, FormatAs.OUTPUT, " & ", "(", ")");
            }
            return variable.symbol;
        } else if (type instanceof RawType raw) {
            return raw.text;
        } else if (type instanceof AndType and) {
            return joinOrEmpty(and.members, as, " & ", "(", ")");
        } else if (type instanceof OrType or) {
            return joinOrEmpty(or.members, as, " | ", "(", ")");
        } else if (type instanceof LiteralType literal) {
            var content = literal.value;
            if (content instanceof Character c) {
                content = String.valueOf(c);
            }
            if (content instanceof String str) {
                return "\"" + str.replace("\"", "\\\"") + "\"";
            }
            return String.valueOf(content);
        }
        return "<unsupported " + type + ">";
    }

    public static String joinOrEmpty(Iterable<? extends Type> types, FormatAs as, CharSequence delimiter) {
        return joinOrEmpty(types, as, delimiter, "", "");
    }

    public static String joinOrEmpty(
        Iterable<? extends Type> types,
        FormatAs as,
        CharSequence delimiter,
        CharSequence prefix,
        CharSequence suffix
    ) {
        var joiner = new StringJoiner(delimiter, prefix, suffix);
        joiner.setEmptyValue("");
        for (var type : types) {
            joiner.add(format(type, as));
        }
        return joiner.toString();
    }

    public enum FormatAs {
        DECLARATION,
        INPUT,
        OUTPUT
    }
}
