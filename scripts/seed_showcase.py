"""为「橱窗」准备一套可信的演示数据（独立租户，不碰演示环境外的账套）。

用法（后端跑在 8080）：
    python scripts/seed_showcase.py            # 建租户 + 主数据 + 半年单据
    python scripts/seed_showcase.py --reset    # 先清空该租户再灌（仅限本脚本建的租户）

为什么单独起租户：README 截图不能带「冒烟物料479670」这类回归测试数据，
但也不能为了截图去删主账套的真实数据，所以在同一个库里开一个只放演示数据的账套。
"""
import argparse
import json
import sys
import urllib.error
import urllib.request
from datetime import date, timedelta

BASE = "http://localhost:8080"
TENANT_CODE = "qdshow2"
TENANT_NAME = "青岛精工机械有限公司"
ADMIN_USER = "demo"
ADMIN_PASS = "Demo@2026"


def call(path, method="GET", body=None, token=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            payload = json.loads(resp.read().decode())
    except urllib.error.HTTPError as e:
        text = e.read().decode(errors="replace")
        raise SystemExit(f"{method} {path} -> {e.code}\n{text[:600]}")
    if payload.get("code") not in (0, 200, None):
        raise SystemExit(f"{method} {path} -> {payload}")
    return payload.get("data")


def login(username, password, tenant=None):
    body = {"username": username, "password": password}
    if tenant:
        body["tenantCode"] = tenant
    return call("/api/auth/login", "POST", body)["token"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--reset", action="store_true")
    args = ap.parse_args()

    root = login("admin", "admin123")
    tenants = call("/api/system/tenants?page=1&size=50", token=root)["records"]
    existing = next((t for t in tenants if t["code"] == TENANT_CODE), None)
    if existing and not args.reset:
        print(f"租户 {TENANT_CODE} 已存在（id={existing['id']}），继续补数据")
    elif not existing:
        tid = call(
            "/api/system/tenants",
            "POST",
            {
                "code": TENANT_CODE,
                "name": TENANT_NAME,
                "plan": "free",
                "contactName": "演示账号",
                "contactPhone": "0532-88886666",
                "adminUsername": ADMIN_USER,
                "adminPassword": ADMIN_PASS,
            },
            token=root,
        )
        print("租户已开通 id=", tid)
    else:
        raise SystemExit("--reset 需要手工先清库，本脚本不负责删数据")

    tk = login(ADMIN_USER, ADMIN_PASS, tenant=TENANT_CODE)
    print("租户管理员登录 OK")

    # 仓库（脚本可重复执行：已存在就复用，不重复建）
    def ids_by_code(path):
        rows = call(f"{path}?page=1&size=200", token=tk)["records"]
        return {r["code"]: r["id"] for r in rows}

    wh = ids_by_code("/api/md/warehouses")
    for code, name, addr, mgr in (
        ("WH01", "主仓", "青岛城阳区锦宏西路 12 号", "王磊"),
        ("WH02", "备件仓", "青岛城阳区锦宏西路 12 号 B 区", "刘洋"),
    ):
        if code not in wh:
            wh[code] = call("/api/md/warehouses", "POST", {"code": code, "name": name, "address": addr, "manager": mgr}, token=tk)
    wh_main = wh["WH01"]
    print("仓库:", wh)

    # 物料：阀门/法兰/密封件这一挂，贴近机电类中小企业
    materials = [
        ("V-001", "球阀 DN25", "DN25 PN16 不锈钢", "阀门", 86, 148, 132, 40, 0, 0),
        ("V-002", "不锈钢法兰 DN50", "DN50 PN16 304", "管件", 32, 58, 52, 80, 0, 0),
        ("V-004", "O 型密封圈 φ50", "φ50 丁腈橡胶", "密封件", 3.2, 6.5, 5.6, 300, 1, 540),
        ("V-006", "电动蝶阀 DN80", "DN80 220V 开关型", "阀门", 420, 680, 620, 15, 0, 0),
        ("B-101", "深沟球轴承 6205", "6205-2RS", "轴承", 12.5, 24, 21, 200, 0, 0),
        ("B-102", "圆锥滚子轴承 30206", "30206", "轴承", 38, 66, 58, 60, 0, 0),
        ("M-201", "三相异步电机 1.5kW", "YE3-90L-4", "电机", 560, 880, 820, 10, 0, 0),
        ("M-202", "摆线针轮减速机", "BWD-1.5-59", "减速机", 980, 1580, 1480, 6, 0, 0),
        ("P-301", "液压油缸 HSG 63", "HSG63/35-500", "液压件", 760, 1180, 1100, 8, 0, 0),
        ("P-302", "齿轮泵 CBN-E310", "CBN-E310", "液压件", 210, 340, 310, 20, 0, 0),
        ("S-401", "接近开关 M18", "LJ18A3-8-Z/BX", "电气", 18, 36, 32, 100, 0, 0),
        ("S-402", "光电传感器 E3Z", "E3Z-D61", "电气", 96, 168, 150, 30, 0, 0),
    ]
    # 计量单位：物料表单的下拉从这里取，新账套默认没有这几条
    units = [("U01", "个"), ("U02", "箱"), ("U03", "台"), ("U04", "套"), ("U05", "米"), ("U06", "公斤")]
    have_units = {u["code"] for u in call("/api/md/units?page=1&size=100", token=tk)["records"]}
    for code, name in units:
        if code not in have_units:
            call("/api/md/units", "POST", {"code": code, "name": name, "status": 1}, token=tk)
    print("单位:", len(units))

    mat_ids = ids_by_code("/api/md/materials")
    for code, name, spec, cat, buy, sale, floor, safe, batch, shelf in materials:
        if code in mat_ids:
            continue
        mat_ids[code] = call(
            "/api/md/materials",
            "POST",
            {
                "code": code,
                "name": name,
                "spec": spec,
                "category": cat,
                "unitName": "个",
                "purchasePrice": buy,
                "salePrice": sale,
                "minPrice": floor,
                "safetyStock": safe,
                "batchManaged": batch,
                "shelfLifeDays": shelf or None,
                "taxRate": 13,
                "status": 1,
            },
            token=tk,
        )
    print("物料:", len(mat_ids))

    customers = [
        ("C-001", "青岛海联机械有限公司", "张启明", "13805321122", 300000),
        ("C-002", "潍坊鲁东重工股份有限公司", "李海峰", "13906367788", 450000),
        ("C-003", "烟台金鹏食品装备有限公司", "孙丽", "13505359900", 200000),
        ("C-004", "淄博华辰化工设备厂", "周成", "13864312200", 150000),
        ("C-005", "威海船舶配套有限公司", "王振", "13306317766", 260000),
        ("C-006", "济南通用机电经营部", "刘伟", "13705318899", 80000),
    ]
    cust_ids = ids_by_code("/api/md/customers")
    for code, name, contact, phone, credit in customers:
        if code in cust_ids:
            continue
        cust_ids[code] = call("/api/md/customers", "POST", {"code": code, "name": name, "contact": contact, "phone": phone, "creditLimit": credit, "status": 1}, token=tk)
    print("客户:", len(cust_ids))

    suppliers = [
        ("S-001", "宁波精工标准件有限公司", "陈立", "0574-87651234"),
        ("S-002", "温州永嘉阀门厂", "林国栋", "0577-67321890"),
        ("S-003", "洛阳轴承集团销售公司", "赵斌", "0379-64567812"),
        ("S-004", "上海雷普电气有限公司", "徐峰", "021-57881234"),
        ("S-005", "济南液压件有限公司", "马强", "0531-87961234"),
    ]
    sup_ids = ids_by_code("/api/md/suppliers")
    for code, name, contact, phone in suppliers:
        if code in sup_ids:
            continue
        sup_ids[code] = call("/api/md/suppliers", "POST", {"code": code, "name": name, "contact": contact, "phone": phone, "status": 1}, token=tk)
    print("供应商:", len(sup_ids))

    # 已有单据就不再灌第二遍：重复跑脚本不该把演示数据翻倍
    existing_orders = call("/api/pur/orders?page=1&size=1", token=tk)["total"]
    if existing_orders >= 5:
        print(f"该租户已有 {existing_orders} 张采购订单，跳过单据生成")
        print("主数据完成。物料 id 示例:", list(mat_ids.items())[:3])
        return

    seed_documents(tk, wh_main, mat_ids, cust_ids, sup_ids, materials, customers, suppliers)
    print("主数据与单据完成")


def seed_documents(tk, wh, mat_ids, cust_ids, sup_ids, materials, customers, suppliers):
    """半年单据：每月 2 张采购 + 2 张入库 + 3 张销售 + 3 张出库，外加进销发票。

    数量按“进货多于出货”安排，保证每个月末都有库存，库龄才有四档。
    """
    plan = [
        # (月份, 供应商, [(物料, 采购数量, 采购价, 生产日期或 None)], 销售 [(客户, 物料, 数量)])
        # 密封圈分三批到货、最早一批刻意压到临期，批次余量与效期预警才有东西可看
        ("2026-07", "S-001",
         [("V-001", 120, 86, None), ("V-002", 240, 32, None), ("V-004", 600, 3.2, "2025-07-01")],
         [("C-001", "V-001", 30), ("C-002", "V-002", 60)]),
        ("2026-08", "S-002",
         [("V-006", 12, 420, None)],
         [("C-003", "V-006", 2), ("C-001", "V-004", 200)]),
        ("2026-09", "S-003",
         [("B-101", 300, 12.5, None), ("B-102", 80, 38, None), ("V-004", 700, 3.2, "2026-03-01")],
         [("C-004", "B-101", 60), ("C-005", "B-102", 15)]),
        ("2026-10", "S-004",
         [("S-401", 200, 18, None), ("S-402", 60, 96, None)],
         [("C-006", "S-401", 40), ("C-003", "S-402", 8), ("C-003", "V-004", 180)]),
        ("2026-11", "S-005",
         [("P-301", 24, 760, None), ("P-302", 45, 210, None), ("V-004", 500, 3.2, "2026-09-01")],
         [("C-002", "P-301", 4), ("C-001", "P-302", 8)]),
        ("2026-12", "S-001",
         [("M-201", 15, 560, None), ("M-202", 9, 980, None)],
         [("C-005", "M-201", 2), ("C-004", "M-202", 1), ("C-002", "V-004", 150)]),
    ]
    sale_of = {row[0]: row[5] for row in materials}

    cust_name = {row[0]: row[1] for row in customers}
    sup_name = {row[0]: row[1] for row in suppliers}
    batch_codes = {row[0] for row in materials if row[8]}

    def pick_batch(mat_id):
        """批次管理物料出库必须带批次号：按效期先进先出，取最早到期且有余额的那批。"""
        rows = [b for b in call("/api/inv/batches?page=1&size=200", token=tk)
                if b["materialId"] == mat_id and float(b["qty"]) > 0]
        rows.sort(key=lambda b: (b.get("expiryDate") or "9999-12-31"))
        return rows[0]["batchNo"] if rows else None

    inv_seq = 100
    for month, sup, buys, sells in plan:
        y, m = month.split("-")
        po_date = f"{month}-04"
        receipt_date = f"{month}-06"

        # 该月已有采购单就跳过：反复执行脚本不会把历史单据翻倍
        exist = call(f"/api/pur/orders?page=1&size=1&startDate={month}-01&endDate={month}-28", token=tk)["total"]
        if exist:
            print(f"  {month}: 已有单据，跳过")
            continue

        po_items = [{"materialId": mat_ids[code], "qty": qty, "price": price, "unit": "个"} for code, qty, price, _prod in buys]
        po = call("/api/pur/orders", "POST", {
            "supplierId": sup_ids[sup], "orderDate": po_date,
            "expectDate": receipt_date, "warehouseId": wh, "items": po_items,
        }, token=tk)
        call(f"/api/pur/orders/{po}/confirm", "POST", {}, token=tk)

        detail = call(f"/api/pur/orders/{po}", token=tk)
        prod_of = {mat_ids[code]: prod for code, _q, _p, prod in buys}
        ritems = []
        for it in detail["items"]:
            row = {"orderItemId": it["id"], "materialId": it["materialId"], "qty": it["qty"],
                   "price": it["price"], "unit": "个"}
            if it["materialCode"] == "V-004":
                prod = date.fromisoformat(prod_of.get(it["materialId"]) or receipt_date)
                row.update({
                    "batchNo": f"B{y}{m}-{int(it['id']) % 90 + 10}",
                    "productionDate": prod.isoformat(),
                    "expiryDate": (prod + timedelta(days=540)).isoformat(),
                })
            ritems.append(row)
        rid = call("/api/pur/receipts", "POST", {
            "orderId": po, "warehouseId": wh, "receiptDate": receipt_date, "items": ritems,
        }, token=tk)
        call(f"/api/pur/receipts/{rid}/confirm", "POST", {}, token=tk)

        # 进项发票：金额取该入库单合计，含 13% 税
        amount = sum(float(x["qty"]) * float(x["price"]) for x in ritems)
        inv_seq += 1
        call("/api/fin/invoices", "POST", {
            "direction": "IN", "invoiceType": "专票",
            "invoiceNo": f"047123{inv_seq:04d}",
            "partnerId": sup_ids[sup], "partnerName": sup_name[sup],
            "invoiceDate": receipt_date,
            "amountExTax": round(amount / 1.13, 2), "taxRate": 13,
            "taxAmount": round(amount - amount / 1.13, 2), "totalAmount": amount,
        }, token=tk)

        for idx, (cust, code, qty) in enumerate(sells):
            so_date = f"{month}-{10 + idx * 6:02d}"
            ship_date = f"{month}-{11 + idx * 6:02d}"
            so = call("/api/sal/orders", "POST", {
                "customerId": cust_ids[cust], "orderDate": so_date, "warehouseId": wh,
                "items": [{"materialId": mat_ids[code], "qty": qty, "price": sale_of[code], "unit": "个"}],
            }, token=tk)
            call(f"/api/sal/orders/{so}/confirm", "POST", {}, token=tk)
            sd = call(f"/api/sal/orders/{so}", token=tk)
            si = sd["items"][0]
            ship_item = {"orderItemId": si["id"], "materialId": si["materialId"],
                         "qty": si["qty"], "price": si["price"], "unit": "个"}
            if code in batch_codes:
                ship_item["batchNo"] = pick_batch(mat_ids[code])
            sh = call("/api/sal/shipments", "POST", {
                "orderId": so, "warehouseId": wh, "shipmentDate": ship_date,
                "items": [ship_item],
            }, token=tk)
            call(f"/api/sal/shipments/{sh}/confirm", "POST", {}, token=tk)

            inv_seq += 1
            gross = qty * sale_of[code]
            call("/api/fin/invoices", "POST", {
                "direction": "OUT", "invoiceType": "专票",
                "invoiceNo": f"032123{inv_seq:04d}",
                "partnerId": cust_ids[cust], "partnerName": cust_name[cust],
                "invoiceDate": ship_date,
                "amountExTax": round(gross / 1.13, 2), "taxRate": 13,
                "taxAmount": round(gross - gross / 1.13, 2), "totalAmount": gross,
            }, token=tk)
        print(f"  {month}: 采购 1 / 入库 1 / 销售 {len(sells)} / 出库 {len(sells)}")


if __name__ == "__main__":
    main()