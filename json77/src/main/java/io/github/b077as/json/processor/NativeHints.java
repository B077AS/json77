package io.github.b077as.json.processor;

import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;
import javax.tools.StandardLocation;

/**
 * Collects the types that JSON binding will reflect on, starting from the ones given to {@link #add} and following
 * everything they contain: components, fields, accessors, creator and setter parameters, type arguments, supertypes,
 * permitted subtypes and classes named in annotations. {@link #write} then produces the metadata a native image needs.
 * <p>
 * For frameworks that already know which types they exchange. Types reached only through {@code Object}, raw types or an
 * unsealed base class without listed subtypes cannot be seen at build time: add those yourself.
 */
public final class NativeHints {

    private static final String JSON_MODULE = "io.github.b077as.json";

    private final ProcessingEnvironment env;
    private final Set<String> names = new TreeSet<>();
    private final Set<String> seen = new TreeSet<>();
    private final Set<String> warned = new TreeSet<>();

    public NativeHints(ProcessingEnvironment env) {
        this.env = env;
    }

    public void add(TypeMirror type) {
        if (type instanceof ArrayType array) {
            add(array.getComponentType());
            if (array.getComponentType() instanceof DeclaredType component && collected(component)) {
                names.add(env.getElementUtils().getBinaryName((TypeElement) component.asElement()) + "[]");
            }
            return;
        }
        if (type instanceof WildcardType wildcard) {
            if (wildcard.getExtendsBound() != null) {
                add(wildcard.getExtendsBound());
            }
            if (wildcard.getSuperBound() != null) {
                add(wildcard.getSuperBound());
            }
            return;
        }
        if (!(type instanceof DeclaredType declared) || !(declared.asElement() instanceof TypeElement element)) {
            return;
        }
        declared.getTypeArguments().forEach(this::add);
        if (collected(declared) && seen.add(element.getQualifiedName().toString())) {
            visit(element);
        }
    }

    /** True for the application's and libraries' own types; the JDK's need no metadata from us. */
    private static boolean collected(DeclaredType type) {
        String name = ((TypeElement) type.asElement()).getQualifiedName().toString();
        return !name.startsWith("java.") && !name.startsWith("javax.") && !name.startsWith(JSON_MODULE + ".");
    }

    private void visit(TypeElement type) {
        names.add(env.getElementUtils().getBinaryName(type).toString());
        checkAccess(type);
        annotations(type);
        add(type.getSuperclass());
        type.getInterfaces().forEach(this::add);
        type.getPermittedSubclasses().forEach(this::add);
        type.getRecordComponents().forEach(component -> {
            annotations(component);
            add(component.asType());
        });
        for (VariableElement field : ElementFilter.fieldsIn(type.getEnclosedElements())) {
            if (!field.getModifiers().contains(Modifier.STATIC) && !field.getModifiers().contains(Modifier.TRANSIENT)) {
                annotations(field);
                add(field.asType());
            }
        }
        for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
            if (method.getModifiers().contains(Modifier.PRIVATE)) {
                continue;
            }
            annotations(method);
            boolean factory = method.getModifiers().contains(Modifier.STATIC);
            if (!factory && method.getParameters().isEmpty() && method.getReturnType().getKind() != TypeKind.VOID) {
                add(method.getReturnType());
            } else if (!factory && method.getParameters().size() == 1) {
                add(method.getParameters().get(0).asType());
            } else if (factory && method.getSimpleName().contentEquals("builder")) {
                add(method.getReturnType());
            }
        }
        for (ExecutableElement constructor : ElementFilter.constructorsIn(type.getEnclosedElements())) {
            constructor.getParameters().forEach(p -> add(p.asType()));
        }
    }

    /** Classes named by annotations: subtype lists, adapters, builders, mixed-in types. */
    private void annotations(Element element) {
        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            mirror.getElementValues().values().forEach(this::classesIn);
        }
    }

    private void classesIn(AnnotationValue value) {
        Object content = value.getValue();
        if (content instanceof TypeMirror type) {
            add(type);
        } else if (content instanceof AnnotationMirror nested) {
            nested.getElementValues().values().forEach(this::classesIn);
        } else if (content instanceof List<?> list) {
            list.forEach(item -> classesIn((AnnotationValue) item));
        }
    }

    /**
     * In a named module json77 can only reflect on a class whose package is exported (and the class public) or opened
     * to it. Saying so now beats the exception at the first request.
     */
    private void checkAccess(TypeElement type) {
        ModuleElement module = env.getElementUtils().getModuleOf(type);
        PackageElement pkg = env.getElementUtils().getPackageOf(type);
        if (module == null || module.isUnnamed() || module.isOpen()) {
            return;
        }
        boolean isPublic = type.getModifiers().contains(Modifier.PUBLIC);
        for (ModuleElement.Directive directive : module.getDirectives()) {
            if (directive instanceof ModuleElement.OpensDirective opens && opens.getPackage().equals(pkg)
                    && reaches(opens.getTargetModules())) {
                return;
            }
            if (isPublic && directive instanceof ModuleElement.ExportsDirective exports && exports.getPackage().equals(pkg)
                    && reaches(exports.getTargetModules())) {
                return;
            }
        }
        if (warned.add(module.getQualifiedName() + "/" + pkg.getQualifiedName())) {
            env.getMessager().printMessage(Diagnostic.Kind.WARNING, "json77 cannot reflect on " + type.getQualifiedName()
                    + ": add 'opens " + pkg.getQualifiedName() + " to " + JSON_MODULE + ";' to module-info.java", type);
        }
    }

    private static boolean reaches(List<? extends ModuleElement> targets) {
        return targets == null || targets.stream().anyMatch(m -> m.getQualifiedName().contentEquals(JSON_MODULE));
    }

    /**
     * Writes {@code META-INF/native-image/<directory>/reflect-config.json} to the class output, if anything was
     * collected. The directory should be unique to the caller, so that jars do not overwrite each other's file.
     */
    public void write(String directory, Element... originating) throws IOException {
        if (names.isEmpty()) {
            return;
        }
        String path = "META-INF/native-image/" + directory + "/reflect-config.json";
        try (Writer out = env.getFiler().createResource(StandardLocation.CLASS_OUTPUT, "", path, originating).openWriter()) {
            out.write("[\n");
            int left = names.size();
            for (String name : names) {
                out.write("  {\"name\": \"" + name + "\", \"allDeclaredFields\": true, \"allDeclaredMethods\": true, "
                        + "\"allDeclaredConstructors\": true, \"allRecordComponents\": true, \"allPermittedSubclasses\": true}"
                        + (--left > 0 ? ",\n" : "\n"));
            }
            out.write("]\n");
        }
    }
}
