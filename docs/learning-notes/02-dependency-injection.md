# Dependency Injection (DI)

## 1. The 3 Ways Dependencies Get Handed Over
There are three ways a class can receive the tools it needs:

* **Constructor arguments:** You hand the tool over the moment the object is born (`new Car(engine)`). *(This is the most common and recommended way).*
* **Arguments to a factory method:** Instead of calling `new Car()`, you call a helper method like `Car.create(engine)`. The dependency (`engine`) is passed into that creation method.
* **Properties set after construction (Setter Injection):** You create an empty object first (`car = new Car()`), and then hand it the tool afterward using a setter method (`car.setEngine(engine)`).

## 2. "Does not look up its dependencies and does not know the location or class"

* **Without DI:** Inside your `OrderService` class, you explicitly write `Database db = new MySQLDatabase("192.168.1.1")`. Your class knows *exactly* what class it is (`MySQLDatabase`) and *where* to find it (`192.168.1.1`). It is permanently glued to MySQL.
* **With DI:** Your `OrderService` only asks for a generic `Database` interface. It doesn't know if the framework is handing it MySQL, PostgreSQL, or an in-memory fake database. It doesn't go looking for it; it just accepts whatever arrives at the door.

## 3. "Easier to test... interfaces... stub or mock implementations"
Imagine testing a `PaymentService` that charges credit cards:

* If `PaymentService` creates its own `new StripeAPI()` inside itself, running a unit test will **actually charge real money** or fail if your Wi-Fi is off.
* Because you used DI and asked for a generic `PaymentGateway` interface instead, your unit test can pass in a **Fake/Mock Gateway** that pretends to charge the card and always says *"Success!"* You can now test your logic safely, offline, and in milliseconds.

---

## Interview / Quick Answer
**Question:** *"What is Dependency Injection?"*

> **"Dependency Injection is a design pattern where a class receives the objects it needs from the outside, rather than creating them itself.**
>
> **Instead of a class hardcoding `new Database()`, it just asks for a `Database` interface in its constructor, and the framework passes it in. This decouples the code so you can easily swap out implementations—like passing in a fake database when writing unit tests."**

## Constructor-based or setter-based DI

> **The reasonable use for the mix of constructor and setter is to use constructor arguments for mandatory dependencies and setters for optional ones**
> **Note: the annotation @Autowired on setter methods means these dependencies are required!**
> **Note: A larde number of constructor dependencies arguments is a sign of bad code and this class should be splited not to split the dependencies between constructors and setter methods**