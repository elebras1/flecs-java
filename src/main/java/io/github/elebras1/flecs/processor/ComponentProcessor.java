package io.github.elebras1.flecs.processor;

import io.github.elebras1.flecs.annotation.EntityId;
import io.github.elebras1.flecs.internal.codegen.SourceFile;

import javax.annotation.processing.*;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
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
                    this.processRecord(recordElement);
                    this.processedComponents.add(recordElement);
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

    private void processRecord(TypeElement recordElement) throws IOException {

        List<VariableElement> fields = this.extractRecordComponents(recordElement);

        for (VariableElement field : fields) {
            if (!isSupportedType(field.asType()) && !isEnumType(field.asType())) {
                this.messager.printMessage(Diagnostic.Kind.ERROR, "Unsupported field type '" + field.asType() + "'. Supported: " + String.join(", ", SUPPORTED_TYPES) + " or enum", field);
                return;
            }
            if (field.getAnnotation(EntityId.class) != null && !ENTITY_ID_TYPES.contains(field.asType().toString())) {
                this.messager.printMessage(Diagnostic.Kind.ERROR, "@EntityId can only be applied to long or long[] fields, got '" + field.asType() + "'", field);
                return;
            }
        }

        SourceFile javaComponentFile = this.componentGenerator.generate(recordElement, fields);
        javaComponentFile.writeTo(this.filer);

        SourceFile javaComponentViewFile = this.componentViewGenerator.generate(recordElement, fields);
        javaComponentViewFile.writeTo(this.filer);

        if (ComponentMapGenerator.FLECS_PARENT_CLASS_NAME.contentEquals(recordElement.getQualifiedName())) {
            return;
        }

        SourceFile javaComponentMutViewFile = this.componentMutViewGenerator.generate(recordElement, fields);
        javaComponentMutViewFile.writeTo(this.filer);

        SourceFile javaComponentRowFile = this.componentRowViewGenerator.generate(recordElement, fields);
        javaComponentRowFile.writeTo(this.filer);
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

    private boolean isSupportedType(TypeMirror type) {
        return SUPPORTED_TYPES.contains(type.toString());
    }

    private boolean isEnumType(TypeMirror type) {
        if (type.getKind() != TypeKind.DECLARED) {
            return false;
        }
        Element element = ((DeclaredType) type).asElement();
        return element != null && element.getKind() == ElementKind.ENUM;
    }
}