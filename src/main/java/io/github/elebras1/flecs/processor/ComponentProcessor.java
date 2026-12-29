package io.github.elebras1.flecs.processor;

import io.github.elebras1.flecs.annotation.EntityId;
import io.github.elebras1.flecs.annotation.FixedArray;
import io.github.elebras1.flecs.internal.codegen.SourceFile;

import javax.annotation.processing.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;
import java.io.IOException;
import java.util.*;

@SupportedAnnotationTypes("io.github.elebras1.flecs.annotation.Component")
public class ComponentProcessor extends AbstractProcessor {

    private static final Set<String> SUPPORTED_TYPES = Set.of("byte", "short", "int", "long", "float", "double", "boolean", "byte[]", "short[]", "int[]", "long[]", "float[]", "double[]", "boolean[]", "java.lang.String");
    private static final Set<String> ENTITY_ID_TYPES = Set.of("long", "long[]");
    private Messager messager;
    private Filer filer;
    private ComponentGenerator componentGenerator;
    private ComponentViewGenerator componentViewGenerator;
    private ComponentMutViewGenerator componentMutViewGenerator;
    private ComponentRowViewGenerator componentRowViewGenerator;
    private ComponentMapGenerator mapGenerator;
    private List<TypeElement> processedComponents;
    private boolean mapGenerated;

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.messager = processingEnv.getMessager();
        this.filer = processingEnv.getFiler();
        this.componentGenerator = new ComponentGenerator();
        this.componentViewGenerator = new ComponentViewGenerator();
        this.componentMutViewGenerator = new ComponentMutViewGenerator();
        this.componentRowViewGenerator = new ComponentRowViewGenerator();
        this.mapGenerator = new ComponentMapGenerator();
        this.processedComponents = new ArrayList<>();
        this.mapGenerated = false;
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latest();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {

        if (roundEnv.processingOver()) {
            return false;
        }

        for (TypeElement annotation : annotations) {
            for (Element element : roundEnv.getElementsAnnotatedWith(annotation)) {

                if (element.getKind() != ElementKind.RECORD) {
                    this.messager.printMessage(Diagnostic.Kind.ERROR, "@Component can only be applied to records", element);
                    continue;
                }

                try {
                    TypeElement recordElement = (TypeElement) element;
                    if (this.processRecord(recordElement)) {
                        this.processedComponents.add(recordElement);
                    }
                } catch (Exception e) {
                    this.messager.printMessage(Diagnostic.Kind.ERROR, "Failed to process @Component: " + e.getMessage(), element);
                }
            }
        }

        if (!this.mapGenerated && !this.processedComponents.isEmpty() && annotations.isEmpty()) {
            try {
                SourceFile mapFile = this.mapGenerator.generateComponentMap(this.processedComponents);
                mapFile.writeTo(this.filer);
                this.mapGenerated = true;
            } catch (IOException e) {
                this.messager.printMessage(Diagnostic.Kind.ERROR, "Failed to generate ComponentMap: " + e.getMessage());
            }
        }

        return true;
    }

    private boolean processRecord(TypeElement recordElement) throws IOException {

        List<VariableElement> fields = this.extractRecordComponents(recordElement);

        for (VariableElement field : fields) {
            TypeMirror fieldType = field.asType();
            TypeElement nestedType = AbstractGenerator.getNestedComponentType(fieldType);
            if (!isSupportedType(fieldType) && !isEnumType(fieldType) && nestedType == null) {
                if (this.isRecordType(fieldType)) {
                    this.messager.printMessage(Diagnostic.Kind.ERROR, "Nested record field type '" + fieldType + "' must be annotated with @Component and compiled together with '" + recordElement.getSimpleName() + "'", field);
                } else {
                    this.messager.printMessage(Diagnostic.Kind.ERROR, "Unsupported field type '" + fieldType + "'. Supported: " + String.join(", ", SUPPORTED_TYPES) + ", enum or @Component record", field);
                }
                return false;
            }
            if (nestedType != null && this.extractRecordComponents(nestedType).isEmpty()) {
                this.messager.printMessage(Diagnostic.Kind.ERROR, "Nested record field type '" + fieldType + "' must have at least one field", field);
                return false;
            }
            if (field.getAnnotation(EntityId.class) != null && !ENTITY_ID_TYPES.contains(fieldType.toString())) {
                this.messager.printMessage(Diagnostic.Kind.ERROR, "@EntityId can only be applied to long or long[] fields, got '" + fieldType + "'", field);
                return false;
            }
            if (fieldType instanceof ArrayType) {
                FixedArray fixedArray = field.getAnnotation(FixedArray.class);
                if (fixedArray == null) {
                    this.messager.printMessage(Diagnostic.Kind.ERROR, "Missing @FixedArray annotation for array field '" + field.getSimpleName() + "'", field);
                    return false;
                }
                if (fixedArray.length() <= 0) {
                    this.messager.printMessage(Diagnostic.Kind.ERROR, "@FixedArray length must be greater than 0, got: " + fixedArray.length(), field);
                    return false;
                }
            }
        }

        List<String> cycle = this.findCycle(recordElement);
        if (!cycle.isEmpty()) {
            this.messager.printMessage(Diagnostic.Kind.ERROR, "Cyclic component nesting detected (cycle): " + String.join(" -> ", cycle), recordElement);
            return false;
        }

        SourceFile javaComponentFile = this.componentGenerator.generate(recordElement, fields);
        javaComponentFile.writeTo(this.filer);

        SourceFile javaComponentViewFile = this.componentViewGenerator.generate(recordElement, fields);
        javaComponentViewFile.writeTo(this.filer);

        if (ComponentMapGenerator.FLECS_PARENT_CLASS_NAME.contentEquals(recordElement.getQualifiedName())) {
            return true;
        }

        SourceFile javaComponentMutViewFile = this.componentMutViewGenerator.generate(recordElement, fields);
        javaComponentMutViewFile.writeTo(this.filer);

        SourceFile javaComponentRowFile = this.componentRowViewGenerator.generate(recordElement, fields);
        javaComponentRowFile.writeTo(this.filer);

        return true;
    }

    private List<VariableElement> extractRecordComponents(TypeElement recordElement) {
        List<VariableElement> components = new ArrayList<>();
        for (Element e : recordElement.getEnclosedElements()) {
            if (e.getKind() == ElementKind.RECORD_COMPONENT) {
                components.add((VariableElement) e);
            }
        }
        return components;
    }

    private List<String> findCycle(TypeElement root) {
        Map<String, Integer> state = new HashMap<>();
        List<String> path = new ArrayList<>();
        List<String> cycle = new ArrayList<>();
        this.visitForCycle(root, state, path, cycle);
        return cycle;
    }

    private boolean visitForCycle(TypeElement current, Map<String, Integer> state, List<String> path, List<String> cycle) {
        String name = current.getQualifiedName().toString();
        Integer currentState = state.get(name);
        if (currentState != null) {
            if (currentState == 1) {
                int start = path.indexOf(name);
                cycle.addAll(path.subList(start, path.size()));
                cycle.add(name);
                return true;
            }
            return false;
        }

        state.put(name, 1);
        path.add(name);

        for (VariableElement field : this.extractRecordComponents(current)) {
            TypeElement nested = AbstractGenerator.getNestedComponentType(field.asType());
            if (nested != null && this.visitForCycle(nested, state, path, cycle)) {
                return true;
            }
        }

        path.remove(path.size() - 1);
        state.put(name, 2);
        return false;
    }

    private boolean isRecordType(TypeMirror type) {
        TypeMirror baseType = type instanceof ArrayType arrayType ? arrayType.getComponentType() : type;
        if (baseType.getKind() != TypeKind.DECLARED) {
            return false;
        }
        Element element = ((DeclaredType) baseType).asElement();
        return element != null && element.getKind() == ElementKind.RECORD;
    }

    private boolean isSupportedType(TypeMirror type) {
        return SUPPORTED_TYPES.contains(type.toString());
    }

    private boolean isEnumType(TypeMirror type) {
        TypeMirror baseType = type instanceof ArrayType arrayType ? arrayType.getComponentType() : type;
        if (baseType.getKind() != TypeKind.DECLARED) {
            return false;
        }
        Element element = ((DeclaredType) baseType).asElement();
        return element != null && element.getKind() == ElementKind.ENUM;
    }
}
