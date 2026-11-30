/*
 * Copyright (c) 2024-2026 Elide Technologies, Inc.
 * SPDX-License-Identifier: Apache-2.0 OR MIT
 */

package dev.elide.trufflecheck.errorprone;

import com.google.errorprone.VisitorState;
import com.google.errorprone.util.ASTHelpers;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.tools.javac.api.JavacTrees;
import com.sun.tools.javac.code.Flags;
import com.sun.tools.javac.code.Symbol;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Helpers that compiled code reaches (issue #13): a method is compiled when a compiled method calls
 * it, directly or through other such helpers, in the same source file, with a call that can't
 * dispatch elsewhere (a static, private or final method, or a method of a final class). The call
 * walk starts from instance methods of nodes, specializations and exported messages, not from a node
 * class's other static methods, which are often factories that build the tree. The call
 * site itself must be compiled (not after a transfer, in an interpreter-only branch, a lambda, …),
 * and the walk stops at methods that never compile ({@link Truffle#excluded}) and at classes carrying
 * a {@code compiled.never} annotation. {@code compiled.follow=off} turns it off.
 *
 * <p>The walk is bounded ({@link #MAX_DEPTH} calls deep, {@link #MAX_METHODS} methods per file) and
 * computed once per compilation unit.
 */
final class CompiledCode {
  static final int MAX_DEPTH = 8;
  static final int MAX_METHODS = 512;

  private static final WeakHashMap<CompilationUnitTree, Set<Symbol.MethodSymbol>> CACHE = new WeakHashMap<>();
  private static Truffle.CompiledPolicy cachedFor;

  private CompiledCode() {}

  /** The helpers of {@code unit} reached from its compiled roots; empty under {@code compiled.follow=off}. */
  static Set<Symbol.MethodSymbol> reached(CompilationUnitTree unit, VisitorState state) {
    var policy = Truffle.compiledPolicy(state);
    if (!policy.follow()) return Set.of();
    synchronized (CACHE) {
      if (cachedFor != policy) {
        CACHE.clear();
        cachedFor = policy;
      }
      var cached = CACHE.get(unit);
      if (cached != null) return cached;
      var computed = compute(unit, policy, state);
      CACHE.put(unit, computed);
      return computed;
    }
  }

  private record Pending(TreePath method, int depth) {}

  private static Set<Symbol.MethodSymbol> compute(
      CompilationUnitTree unit, Truffle.CompiledPolicy policy, VisitorState state) {
    var visited = new HashSet<Symbol.MethodSymbol>();
    var reached = new HashSet<Symbol.MethodSymbol>();
    var queue = new ArrayDeque<Pending>();
    new TreePathScanner<Void, Void>() {
      @Override
      public Void visitMethod(MethodTree method, Void unused) {
        var symbol = ASTHelpers.getSymbol(method);
        var at = state.withPath(getCurrentPath());
        if (symbol != null
            && !Truffle.excluded(method, symbol, at)
            && Truffle.compiledRoot(symbol, at)
            && Truffle.followRoot(symbol, at)) {
          visited.add(symbol);
          queue.add(new Pending(getCurrentPath(), 0));
        }
        return super.visitMethod(method, unused);
      }
    }.scan(unit, null);

    var trees = JavacTrees.instance(state.context);
    while (!queue.isEmpty() && reached.size() < MAX_METHODS) {
      var next = queue.poll();
      if (next.depth() >= MAX_DEPTH) continue;
      var body = ((MethodTree) next.method().getLeaf()).getBody();
      if (body == null) continue;
      new TreePathScanner<Void, Void>() {
        @Override
        public Void scan(Tree tree, Void unused) {
          if (tree instanceof LambdaExpressionTree || tree instanceof ClassTree) return null;
          return super.scan(tree, unused);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
          follow(call, getCurrentPath());
          return super.visitMethodInvocation(call, unused);
        }

        private void follow(MethodInvocationTree call, TreePath site) {
          var target = ASTHelpers.getSymbol(call);
          if (target == null || target.isConstructor() || !direct(target) || visited.contains(target)) return;
          if (Truffle.compiledLocally(site, state.withPath(site)) == null) return;
          if (!(trees.getTree(target) instanceof MethodTree declaration)) return;
          var path = TreePath.getPath(unit, declaration);
          if (path == null) return; // Declared in another file.
          var at = state.withPath(path);
          visited.add(target);
          if (Truffle.excluded(declaration, target, at) || never(target, policy, at)) return;
          reached.add(target);
          queue.add(new Pending(path, next.depth() + 1));
        }
      }.scan(new TreePath(next.method(), body), null);
    }
    return Collections.unmodifiableSet(reached);
  }

  /** A call that can't dispatch to an override: static, private or final, or a method of a final class. */
  private static boolean direct(Symbol.MethodSymbol target) {
    var flags = target.flags();
    if ((flags & (Flags.STATIC | Flags.PRIVATE | Flags.FINAL)) != 0) return true;
    return target.owner instanceof Symbol.ClassSymbol owner && (owner.flags() & Flags.FINAL) != 0;
  }

  /** A method of a class (or an enclosing class) carrying a {@code compiled.never} annotation. */
  private static boolean never(Symbol.MethodSymbol target, Truffle.CompiledPolicy policy, VisitorState state) {
    if (policy.never().isEmpty()) return false;
    for (Symbol owner = target.owner; owner instanceof Symbol.ClassSymbol; owner = owner.owner) {
      for (var annotation : policy.never()) {
        if (ASTHelpers.hasAnnotation(owner, annotation, state)) return true;
      }
    }
    return false;
  }
}
