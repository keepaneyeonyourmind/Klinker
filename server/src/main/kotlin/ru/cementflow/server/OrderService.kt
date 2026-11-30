package ru.cementflow.server

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import ru.cementflow.server.auth.AccountRole
import ru.cementflow.server.auth.SignedInAccount
import ru.cementflow.server.auth.accessRejected
import ru.cementflow.server.auth.sessionRejected
import java.math.BigDecimal
import java.sql.ResultSet

data class Product(val id: Long, val name: String, val unit: String, val price: BigDecimal)
data class OrderView(val id: Long, val productId: Long, val productName: String, val unit: String, val quantity: Int,
    val unitPrice: BigDecimal, val total: BigDecimal, val customerName: String, val phone: String, val address: String,
    val status: String, val driverName: String?)

@Service
class OrderService(private val jdbc: JdbcTemplate) {
    fun products(): List<Product> = jdbc.query("SELECT id, name, unit, price FROM products ORDER BY id") { rs, _ -> product(rs) }
    @Transactional
    fun orders(account: SignedInAccount): List<OrderView> {
        requireCurrentSession(account)
        val scope = scope(account)
        return jdbc.query(
            "SELECT * FROM orders WHERE ${scope.column} = ? ORDER BY id DESC",
            { rs, _ -> order(rs) }, scope.value,
        )
    }

    @Transactional
    fun get(account: SignedInAccount, id: Long): OrderView {
        requireCurrentSession(account)
        return find(account, id, false)
    }

    @Transactional
    fun create(account: SignedInAccount, details: ValidOrder): OrderView {
        requireCurrentRole(account, AccountRole.CUSTOMER)
        val product = jdbc.query("SELECT id, name, unit, price FROM products WHERE id = ?", { rs, _ -> product(rs) }, details.productId)
            .firstOrNull() ?: throw NotFound("Товар не найден")
        val id = jdbc.queryForObject(
            """INSERT INTO orders
               (product_id, product_name, unit, quantity, unit_price, total, customer_name, phone, address, owner_account_id, workspace_id)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""",
            Long::class.java, product.id, product.name, product.unit, details.quantity, product.price,
            OrderRules.total(product.price, details.quantity), details.customerName, details.phone, details.address,
            account.id, account.workspace,
        ) ?: error("Заказ не создан")
        return find(account, id, false)
    }

    @Transactional
    fun assign(account: SignedInAccount, id: Long, name: String?): OrderView {
        requireCurrentRole(account, AccountRole.EMPLOYEE)
        val driver = DeliveryRules.driver(name)
        val existing = find(account, id, true)
        if (existing.status != DeliveryStatus.WAITING.name) throw Conflict("Доставка уже назначена или завершена")
        jdbc.update("UPDATE orders SET status = ?, driver_name = ? WHERE id = ?", DeliveryStatus.ASSIGNED.name, driver, id)
        return find(account, id, false)
    }

    @Transactional
    fun changeStatus(account: SignedInAccount, id: Long, requested: String?): OrderView {
        requireCurrentRole(account, AccountRole.EMPLOYEE)
        val target = try { DeliveryStatus.valueOf(requested ?: "") } catch (_: IllegalArgumentException) { throw BadRequest("Неизвестный статус доставки") }
        val existing = find(account, id, true)
        val next = DeliveryRules.next(DeliveryStatus.valueOf(existing.status), target)
        jdbc.update("UPDATE orders SET status = ? WHERE id = ?", next.name, id)
        return find(account, id, false)
    }

    private fun find(account: SignedInAccount, id: Long, lock: Boolean): OrderView {
        val scope = scope(account)
        return jdbc.query(
            "SELECT * FROM orders WHERE id = ? AND ${scope.column} = ?" + if (lock) " FOR UPDATE" else "",
            { rs, _ -> order(rs) }, id, scope.value,
        )
            .firstOrNull() ?: throw NotFound("Заказ не найден")
    }

    private fun requireCurrentRole(account: SignedInAccount, role: AccountRole) {
        if (account.role != role) accessRejected()
        requireCurrentSession(account)
    }

    private fun requireCurrentSession(account: SignedInAccount) {
        // Serialize the request with role changes and logout for this account.
        val current = jdbc.query(
            """SELECT 1 FROM auth_accounts WHERE id = ? AND role = ? AND workspace_id = ?
                AND (role = 'CUSTOMER' OR totp_secret IS NOT NULL) FOR SHARE""",
            { _, _ -> true }, account.id, account.role.name, account.workspace,
        )
        if (current.isEmpty()) sessionRejected()
        val active = jdbc.queryForObject(
            """SELECT EXISTS (SELECT 1 FROM auth_sessions
                WHERE token_hash = ? AND account_id = ? AND state = 'AUTHENTICATED'
                    AND expires_at > statement_timestamp())""",
            Boolean::class.javaObjectType, account.sessionHash, account.id,
        )
        if (active != true) sessionRejected()
    }

    private data class Scope(val column: String, val value: Any)

    private fun scope(account: SignedInAccount): Scope = when (account.role) {
        AccountRole.CUSTOMER -> Scope("owner_account_id", account.id)
        AccountRole.EMPLOYEE -> Scope("workspace_id", account.workspace)
        AccountRole.ADMIN -> accessRejected()
    }

    private fun product(rs: ResultSet) = Product(rs.getLong("id"), rs.getString("name"), rs.getString("unit"), rs.getBigDecimal("price"))
    private fun order(rs: ResultSet) = OrderView(rs.getLong("id"), rs.getLong("product_id"), rs.getString("product_name"),
        rs.getString("unit"), rs.getInt("quantity"), rs.getBigDecimal("unit_price"), rs.getBigDecimal("total"),
        rs.getString("customer_name"), rs.getString("phone"), rs.getString("address"), rs.getString("status"), rs.getString("driver_name"))
}
