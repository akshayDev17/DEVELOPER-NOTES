# Encapsulation<a name="encapsulation"></a>

1. binds together data (attributes) and the methods that operate on that data within a single unit – a *class* – while restricting direct access to some of the object's components. 
   1. By using access modifiers (`private`, `protected`, `public`) and exposing controlled interfaces such as getters and setters, a class can protect its internal state from unintended interference and preserve invariants.

2. for instance, 2 classes, Animal and Dog, Dog inherits Animal

   ```java
   class Dog{
       String name;
       double height;
       private weight;
       
       public void setWeight(int newWeight){
           if(newWeight > 0){weight = newWeight;}
           else{ // throw some error}
       }
   }
   ```

   1. if suppose we were to allow someone to directly modify the weight field from outside, then the weight could be set to a negative value

3. instance variables - inside the class, but outside of the method, in the initialiser block of a class

4. local variables - inside a method





* for a non-static variable or a non-static method, it cannot be referenced/called inside a static-method
* a private method cannot be called, even inside the code-body of the class
  * we can create a public method inside the body of this class, that references this private method
  * and then from the outside, call this public method, but ![equation](https://latex.codecogs.com/gif.latex?%7B%5Ccolor%7BRed%7D%20%5Ctextrm%7Bthis%20defeats%20the%20whole%20purpose%20of%20keeping%20a%20private%20method%7D%7D)



# Inheritance<a name="inheritance"></a>

1. **Definition:** Inheritance is a mechanism in object‑oriented programming that allows a new class (subclass) to acquire the properties and behaviors (fields and methods) of an existing class (superclass), enabling reuse and hierarchical relationships.
2. private - variable accessible only inside the object class
    - method callable only within the same class
3. public - variable accessible outside of the class, i.e. by anybody using an instance of that class
4. protected -  method types for subclasses to be able to access a method of their superclass.
   1. `protected final` means that this method being created in the superclass cannot be changed by its subclasses(no `override` will work).
5. using the `@Override` annotation is a good practice among Java developers to notify which methods are being overridden by the subclass.
   1. If programmer makes any mistake such as wrong method name, wrong parameter types while overriding, you would get a compile time error. As by using this annotation you instruct compiler that you are overriding this method. If you don’t use the annotation then the sub class method would behave as a new method (not the overriding method) in sub class.
   2. It improves the readability of the code. So if you change the signature of overridden method then all the sub classes that overrides the particular method would throw a compilation error, which would eventually help you to identify the classes that require changes when you change the signature of a method.
   3. a **method signature** is the method name and the number, type and order of its parameters. Return types and thrown exceptions are not considered to be a part of the method signature.
6. Avoids code duplication
7. changes to the superclass code is instantly reflected in the subclass.



# Polymorphism<a name="poly"></a>

1. **Definition:** Polymorphism is the ability of objects of different classes to be treated as instances of a common supertype, allowing a single interface to invoke methods that exhibit behavior specific to the object's actual runtime class.
2. whenever a method is called for a specific object, java interpreter can detect whether the object belongs to a class and then whether it belongs to any of its subclass(es), and then call the method it if belongs to the subclass.
3. for instance, consider class **Animals** and **Cat** in `Animals.java` and `Cat.java`
4. the `tobby.walkAround()` method is proof that java checks for polymorphism and then returns the method appropriate for the subclass.
5. Another problem is with `*System.out.println(tobby.getToy());*` giving an error
   1. since this method doesn't exist in both the parent and subclass, and even the variable `favToy`  doesn't exist in both Cat and Animal, this error is thrown

   2. Java cannot figure out the methods present only in the subclass if the object declaration is done in this way

      ```java
      Animals tobby = new Cat("Tobby", "Salmon", "Ball");
      ```

   3. if we still want to access methods and variables specific to `Cat` then we have to cast(**typecast**) this Animals object as a Cat object 

5. ```java
   // to check whether a given object is of a given class
   objectName instanceof className
   ```
   
6. `public final` final is the keyword to denote that a variable cannot be changed by its subclasses(no override allowed).





# Interfaces<a name="interface"></a>
- a reference type that defines a contract consisting of abstract method signatures and constant variables. 
   - specifies *what* a class must do, without providing the implementation, allowing unrelated classes to share a common set of behaviors.
- Java (unlike python) doesn't allow inheritance from multiple classes, hence interface is used.
- any number of interfaces can be used to define a class
- **only abstract methods allowed**
- You use interfaces when you want to force the user to implement every method in the class.
- normal practice to use **adjectives** for interface-names
- interface can be thought of as an **empty class**, with only constants and methods declared
   1. the variables cannot be altered by any class that *implements this interface*
   2. the declaration of methods(and the arguments that they take) cannot be changed by any class that implements this interface.
- Suppose you have some types A, B, and C. An interface says:
   > **A, B, and C all satisfy property/contract X.**
- if the interface is public, all methods declared are by default `public abstract`
- and also in a class that implements this interface, we will need to specify `public <datatype> <methodName>` for the methods are already declared inside the interface.
- The `Cloneable` interface lets you make clones of a particular class that implements it
   1. we still need to write the exception handling for clone not supported, even though its handled by the java compiler
   2. `Test14.java` confirms that on implementing a clone method for a superclass, all its subclasses also got that clone method, without themselves being direct implementations of `Cloneable` interface
   3. if we simply assign a object to another object, i.e. `Animal x = animal;` this just makes the variable x refer to the original object animal, but if `Animal x = (Animals) animal.clone(); ` will actually create a new object, which is the clone of the original one, but with a **different hashCode** .
- classes from different inheritance trees can use a common interface
- `Democracy` — Interface

   - **Purpose:** Define what a system must provide to qualify as a democracy.
   - **Represents:** A **contract/capability**, not a shared implementation.
   - The interface might specify concepts such as:
   > * `Election()` 
   > * `VoterList()`
   > * `VoterQualifications()`
   > * `Representation()`
   - Different countries can implement these concepts **completely differently**.
   - The interface doesn't prescribe the underlying mechanism; it only says that the implementing system must satisfy the contract.
   - **Mental model:** 
      > "If you claim to be a `Democracy`, you must provide these capabilities."

# Abstract Class<a name="abstract-class"></a>

- You use an abstract when you only want the user to implement some of the methods.
- `Crashable` is the abstract class
   1. the method `youCrashed()` is already implemented
   2. other methods are only declared, hence they should be implemented by any other class that extends this class.
- We cannot create any objects from an abstract class
- there is no difference between `abstract public className`  and  `public abstract className` in terms of end-result.
- **The abstract class provides the skeleton, and subclasses fill in the missing pieces.**
* `Election` — Abstract Base Class

* **Purpose:** Define the **common structure/lifecycle** of an election while allowing particular electoral systems to customize parts of it.
* **Represents:** A **shared foundation + customizable behavior**.
* The abstract class can implement things common to elections, such as:

  * Opening the election
  * Collecting ballots
  * Common voter/ballot validation
  * Closing/finalizing the election
* It can leave certain operations abstract, such as:

  * Determining the winner
  * Interpreting/counting votes
  * System-specific candidate/ballot validation
* Different concrete election types then specialize those parts:

  * First-past-the-post
  * Preferential/ranked-choice (USA has this: voters fill up preference orders unlike voting for a single candidate, this way if their 1st choice in nowhere in the race, then amongst whoever are, the highest in the preference order of this voter gets their vote.)
  * Proportional/representative systems
  * Other electoral mechanisms
* **Mental model:**

  > "I know the general process of an election; you, the particular electoral system, tell me how the variable parts work."

### The distinction in one line

* **`Democracy` interface:** *"You must satisfy this contract."*
* **`Election` abstract class:** *"You inherit this common process, and customize the parts that vary."*



* `hashCode()` - returns the integer hash code value of the object
  * An object hash code value can change in multiple executions of the same application.
  * If two objects are equal according to equals() method, then their hash code must be same.
  * If two objects are unequal according to equals() method, their hash code are not required to be different. Their hash code value may or may-not be equal.
  * [reference](https://www.journaldev.com/21095/java-equals-hashcode#:~:text=Java Object hashCode() is,of hashCode() method is%3A&text=An object hash code value,hash code must be same.) and [how is hashmap implemented in java](https://www.journaldev.com/11560/java-hashmap#how-hashmap-works-in-java)
