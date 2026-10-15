---
name: Kotlin Android view initializers
description: Kotlin initialization order and recursive inference when anonymous Android views reference themselves.
---

When an anonymous Android `View` is being created in a property initializer, callbacks defined inside it should use the current view receiver for inherited view operations instead of reading the enclosing property that is still being initialized. An explicit property type may remove recursive type inference but does not make an early property read safe.

**Why:** A release build exposed both recursive type inference and a “variable must be initialized” error after a callback referenced its enclosing view property during initialization.

**How to apply:** In anonymous view overrides or lambdas lexically inside them, call inherited operations on the current receiver (or give the view property an explicit type where useful); avoid `this@Owner.view` until initialization is complete.
