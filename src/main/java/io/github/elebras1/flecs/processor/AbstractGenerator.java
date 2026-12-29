package io.github.elebras1.flecs.processor;

import io.github.elebras1.flecs.annotation.Component;
import io.github.elebras1.flecs.annotation.FixedArray;
import io.github.elebras1.flecs.annotation.FixedString;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import static io.github.elebras1.flecs.processor.ComponentGenerator.DEFAULT_STRING_SIZE;

public abstract class AbstractGenerator implements Generator {

    protected String getPackageName(TypeElement element) {
        Element current = element.getEnclosingElement();
        while (current != null && !(current instanceof PackageElement)) {
            current = current.getEnclosingElement();
        }
        return current != null ? ((PackageElement) current).getQualifiedName().toString() : "";
    }

    protected String getGetterMethod(String type) {
        return switch (type) {
            case "byte" -> "getByte";
            case "short" -> "getShort";
            case "int" -> "getInt";
            case "long" -> "getLong";
            case "float" -> "getFloat";
            case "double" -> "getDouble";
            case "boolean" -> "getBoolean";
            case "byte[]" -> "getByteArray";
            case "short[]" -> "getShortArray";
            case "int[]" -> "getIntArray";
            case "long[]" -> "getLongArray";
            case "float[]" -> "getFloatArray";
            case "double[]" -> "getDoubleArray";
            case "boolean[]" -> "getBooleanArray";
            case "java.lang.String" -> "getFixedString";
            default -> throw new IllegalArgumentException("Unsupported type: " + type);
        };
    }

    protected TypeElement getNestedComponentType(VariableElement field) {
        return getNestedComponentType(field.asType());
    }

    static TypeElement getNestedComponentType(TypeMirror type) {
        TypeMirror baseType = type instanceof ArrayType arrayType ? arrayType.getComponentType() : type;
        if (baseType.getKind() != TypeKind.DECLARED) {
            return null;
        }
        Element element = ((DeclaredType) baseType).asElement();
        if (element instanceof TypeElement typeElement
                && typeElement.getKind() == ElementKind.RECORD
                && typeElement.getAnnotation(Component.class) != null) {
            return typeElement;
        }
        return null;
    }

    protected boolean isNestedComponent(VariableElement field) {
        return this.getNestedComponentType(field) != null;
    }

    protected boolean isNestedComponentArray(VariableElement field) {
        return field.asType() instanceof ArrayType && this.getNestedComponentType(field) != null;
    }

    protected String getRecordTypeName(TypeElement recordElement) {
        return recordElement.getQualifiedName().toString();
    }

    protected String getGeneratedClassReference(TypeElement recordElement, String suffix) {
        String packageName = this.getPackageName(recordElement);
        String simpleName = recordElement.getSimpleName().toString() + suffix;
        return packageName.isEmpty() ? simpleName : packageName + "." + simpleName;
    }

    protected String getComponentReference(TypeElement recordElement) {
        return this.getGeneratedClassReference(recordElement, "Component");
    }

    protected String getViewReference(TypeElement recordElement) {
        return this.getGeneratedClassReference(recordElement, "View");
    }

    protected String getMutViewReference(TypeElement recordElement) {
        return this.getGeneratedClassReference(recordElement, "MutView");
    }

    protected String getNestedComponentReference(VariableElement field) {
        TypeElement nestedType = this.getNestedComponentType(field);
        if (nestedType == null) {
            return null;
        }
        return this.getComponentReference(nestedType);
    }

    protected String getNestedViewReference(VariableElement field) {
        TypeElement nestedType = this.getNestedComponentType(field);
        if (nestedType == null) {
            return null;
        }
        return this.getViewReference(nestedType);
    }

    protected String getNestedMutViewReference(VariableElement field) {
        TypeElement nestedType = this.getNestedComponentType(field);
        if (nestedType == null) {
            return null;
        }
        return this.getMutViewReference(nestedType);
    }

    protected boolean isEnum(VariableElement field) {
        return isEnumType(field.asType());
    }

    protected boolean isEnumArray(VariableElement field) {
        return field.asType() instanceof ArrayType arrayType && isEnumType(arrayType.getComponentType());
    }

    protected boolean isEnumType(TypeMirror type) {
        if (type.getKind() != TypeKind.DECLARED) {
            return false;
        }
        Element element = ((DeclaredType) type).asElement();
        return element != null && element.getKind() == ElementKind.ENUM;
    }

    protected String getEnumTypeName(VariableElement field) {
        TypeMirror type = field.asType();
        return type instanceof ArrayType arrayType ? arrayType.getComponentType().toString() : type.toString();
    }

    protected int getStringSize(VariableElement field) {
        FixedString annotation = field.getAnnotation(FixedString.class);
        if (annotation != null) {
            int size = annotation.length();
            if ((size & (size - 1)) != 0) {
                throw new IllegalArgumentException("Field '" + field.getSimpleName() + "': @FixedString size must be a power of 2. Got: " + size);
            }
            return size;
        }
        return DEFAULT_STRING_SIZE;
    }

    protected int getArrayLength(VariableElement field) {
        FixedArray annotation = field.getAnnotation(FixedArray.class);
        if (annotation != null) {
            int length = annotation.length();
            if (length <= 0) {
                throw new IllegalArgumentException("Field '" + field.getSimpleName() + "': @FixedArray length must be greater than 0. Got: " + length);
            }
            return length;
        }
        throw new IllegalArgumentException("Field '" + field.getSimpleName() + "': Missing @FixedArray annotation for array type.");
    }
}
