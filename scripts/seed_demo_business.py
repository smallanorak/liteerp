#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
LiteERP 业务演示数据生成脚本（线上/本地通用）

按真实使用场景铺一套可讲故事的账：
  单位 → 仓库 → 物料/客户/供应商 → 采购订单 → 采购入库 → 销售订单 → 销售出库
  → 采购退货 / 销售退货 → 收付款核销 → 发票与票单勾稽 → 库存调整 / 仓库调拨

用法：
  BASE_URL=http://127.0.0.1:8081 ERP_USER=<账号> ERP_PASSWORD=<口令> python3 seed_demo_business.py
  （账号口令从部署环境的环境变量取，不要写进脚本或文档）

幂等：所有主数据编码以 DM 开头、单据备注带「演示数据」前缀，重复执行会先跳过已存在的主数据，
      单据按 remark 标记跳过，不会无限堆数据。
"""
import json
import os
import random
import urllib.error
import urllib.request
from datetime import date, timedelta

BASE = os.environ.get("BASE_URL", "http://127.0.0.1:8081")
USER = os.environ.get("ERP_USER", "")
PWD = os.environ.get("ERP_PASSWORD", "")
TAG = "演示数据"

TOKEN = None
STAT = {"created": 0, "skipped": 0}


# ---------------------------------------------------------------- HTTP
SUCCESS = {"OK", "0", 0, 200, "SUCCESS"}


def call(method, path, body=None, expect=None):
    data = json.dumps(body, ensure_ascii=False).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if TOKEN:
        req.add_header("Authorization", "Bearer " + TOKEN)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            out = json.loads(resp.read().decode())
    except urllib.error.HTTPError as e:
        detail = e.read().decode(errors="replace")[:400]
        raise RuntimeError(f"{method} {path} -> HTTP {e.code} {detail}") from None
    ok = expect if expect is not None else SUCCESS
    if out.get("code") not in ok:
        raise RuntimeError(f"{method} {path} -> {out.get('code')} {out.get('message') or out.get('msg')}")
    return out.get("data")


def login():
    global TOKEN
    if not USER or not PWD:
        raise SystemExit("未提供账号口令：请设置环境变量 ERP_USER / ERP_PASSWORD")
    TOKEN = call("POST", "/api/auth/login", {"username": USER, "password": PWD})["token"]


# ---------------------------------------------------------------- 基础数据
UNITS = [("DM-U01", "个"), ("DM-U02", "件"), ("DM-U03", "箱"), ("DM-U04", "公斤"),
         ("DM-U05", "卷"), ("DM-U06", "包")]

WAREHOUSES = [
    ("DM-W01", "青岛主仓", "青岛市城阳区流亭工业园 3 号库", "王强", "13800000001"),
    ("DM-W02", "广州南仓", "广州市白云区太和物流园 B2", "陈立", "13800000002"),
]

# code, name, spec, category, unit, 进价, 售价, 最低售价, 安全库存, 批次管理, 保质期天
MATERIALS = [
    ("DM-M001", "贴片电阻 0603 10KΩ", "0603 1%", "电子元件", "个", 0.02, 0.05, 0.03, 50000, 0, 0),
    ("DM-M002", "贴片电容 0805 100nF", "0805 50V", "电子元件", "个", 0.03, 0.07, 0.05, 50000, 0, 0),
    ("DM-M003", "LED 灯珠 白光 2835", "2835 0.2W", "电子元件", "个", 0.08, 0.18, 0.12, 20000, 0, 0),
    ("DM-M004", "双层 PCB 电路板", "100×80mm 1.6mm", "电子元件", "件", 6.80, 12.50, 10.00, 800, 0, 0),
    ("DM-M005", "XH2.54 连接器 4P", "4 针 直插", "电子元件", "个", 0.35, 0.80, 0.60, 5000, 0, 0),
    ("DM-M006", "12V 继电器 HK4100F", "10A 250VAC", "电子元件", "个", 1.60, 3.20, 2.60, 2000, 0, 0),
    ("DM-M007", "304 不锈钢内六角螺丝 M6×20", "M6×20 全牙", "五金配件", "个", 0.18, 0.40, 0.30, 20000, 0, 0),
    ("DM-M008", "深沟球轴承 6204-2RS", "20×47×14", "五金配件", "个", 6.50, 11.00, 9.00, 500, 0, 0),
    ("DM-M009", "压缩弹簧 0.8×10×30", "65Mn", "五金配件", "个", 0.12, 0.30, 0.22, 10000, 0, 0),
    ("DM-M010", "平垫片 M8 镀锌", "M8×16", "五金配件", "个", 0.03, 0.08, 0.06, 30000, 0, 0),
    ("DM-M011", "活动扳手 8 寸", "铬钒钢", "五金配件", "件", 11.00, 22.00, 18.00, 200, 0, 0),
    ("DM-M012", "麻花钻头 6mm", "HSS 含钴", "五金配件", "件", 3.20, 6.50, 5.00, 500, 0, 0),
    ("DM-M013", "五层瓦楞纸箱 400×300×300", "BC 楞 五层", "包装耗材", "个", 3.10, 5.80, 4.80, 3000, 0, 0),
    ("DM-M014", "气泡膜 50cm×50m", "单面 加厚", "包装耗材", "卷", 32.00, 55.00, 46.00, 200, 0, 0),
    ("DM-M015", "PE 缠绕膜 50cm 3kg", "工业级", "包装耗材", "卷", 18.50, 32.00, 26.00, 300, 0, 0),
    ("DM-M016", "热敏标签纸 60×40", "1000 张/卷", "包装耗材", "卷", 8.60, 15.00, 12.00, 500, 0, 0),
    ("DM-M017", "透明封箱胶带 4.5cm", "45mm×100m", "包装耗材", "卷", 2.40, 4.50, 3.60, 2000, 0, 0),
    ("DM-M018", "木托盘 1200×1000", "熏蒸处理", "包装耗材", "个", 62.00, 98.00, 85.00, 100, 0, 0),
    ("DM-M019", "A4 复印纸 70g", "500 张/包", "办公用品", "包", 16.50, 26.00, 22.00, 500, 1, 730),
    ("DM-M020", "硒鼓 CF228A", "兼容 惠普", "办公用品", "个", 58.00, 110.00, 92.00, 100, 1, 1095),
    ("DM-M021", "中性签字笔 0.5mm", "黑 12 支/盒", "办公用品", "盒", 8.00, 15.00, 12.00, 300, 0, 0),
    ("DM-M022", "档案盒 A4 55mm", "牛皮纸", "办公用品", "个", 3.80, 7.50, 6.00, 500, 0, 0),
    ("DM-M023", "订书机 12 号", "金属 可订 25 页", "办公用品", "件", 9.50, 18.00, 15.00, 200, 0, 0),
    ("DM-M024", "工业酒精 2L", "75% 乙醇", "耗材", "件", 12.00, 22.00, 18.00, 300, 1, 365),
]

# code, name, 联系人, 电话, 地址, 信用额度
CUSTOMERS = [
    ("DM-C01", "青岛海纳机电设备有限公司", "李海", "13853210001", "青岛市市北区山东路 118 号", 5000000),
    ("DM-C02", "山东恒信商贸有限公司", "张勇", "13805310002", "济南市历下区经十路 2766 号", 3000000),
    ("DM-C03", "江苏联合电子科技有限公司", "王敏", "13851230003", "苏州市工业园区星湖街 328 号", 4000000),
    ("DM-C04", "上海申宏智能装备有限公司", "周涛", "13816300004", "上海市闵行区申北路 55 号", 6000000),
    ("DM-C05", "北京京诚办公用品有限公司", "刘洋", "13801000005", "北京市朝阳区北四环东路 6 号", 2000000),
    ("DM-C06", "广东粤海五金制造有限公司", "陈伟", "13802000006", "佛山市南海区桂城工业区 12 栋", 3500000),
    ("DM-C07", "浙江润达包装材料有限公司", "吴静", "13857100007", "温州市龙湾区永兴街道 88 号", 2500000),
    ("DM-C08", "河北鑫源物资有限公司", "赵磊", "13803110008", "石家庄市裕华区建设南大街 21 号", 1500000),
    ("DM-C09", "成都天府电子有限公司", "孙鹏", "13802800009", "成都市高新区天府大道中段 1234 号", 3000000),
    ("DM-C10", "天津渤海工贸有限公司", "马超", "13802200010", "天津市滨海新区开发区第二大街 9 号", 2000000),
]

SUPPLIERS = [
    ("DM-S01", "深圳华强电子元器件有限公司", "黄工", "13902400001", "深圳市福田区华强北路 1019 号", "中国银行深圳华强支行", "6217 8500 0000 1234"),
    ("DM-S02", "苏州精密电子元件厂", "沈峰", "13905120002", "苏州市吴中区木渎镇金枫路 18 号", "工商银行苏州分行", "6217 8500 0000 2345"),
    ("DM-S03", "东莞立信五金制品有限公司", "林浩", "13907690003", "东莞市长安镇乌沙社区兴发路 6 号", "建设银行东莞分行", "6217 8500 0000 3456"),
    ("DM-S04", "义乌恒美包装制品有限公司", "金燕", "13905790004", "义乌市北苑街道春晗路 66 号", "农业银行义乌分行", "6217 8500 0000 4567"),
    ("DM-S05", "青岛晨光办公用品有限公司", "曲明", "13905320005", "青岛市李沧区九水东路 320 号", "招商银行青岛分行", "6217 8500 0000 5678"),
    ("DM-S06", "天津北辰标准件有限公司", "高翔", "13902200006", "天津市北辰区双街工业园 8 号", "交通银行天津分行", "6217 8500 0000 6789"),
    ("DM-S07", "宁波东力轴承有限公司", "方磊", "13905740007", "宁波市鄞州区首南街道甬江大道 400 号", "中国银行宁波分行", "6217 8500 0000 7890"),
    ("DM-S08", "潍坊恒泰化工原料有限公司", "王军", "13905360008", "潍坊市奎文区东风东街 5600 号", "邮政储蓄潍坊分行", "6217 8500 0000 8901"),
]

# 采购订单：供应商序号, 订单日期, 行（物料序号, 数量）
PURCHASE_PLAN = [
    (0, "2026-09-08", [(0, 200000), (1, 150000)]),
    (1, "2026-09-15", [(2, 60000), (3, 1200), (4, 8000)]),
    (2, "2026-09-24", [(5, 4000), (6, 60000), (7, 1200)]),
    (3, "2026-10-09", [(12, 6000), (13, 400), (14, 600)]),
    (4, "2026-10-16", [(18, 1500), (19, 300), (20, 800), (21, 1000)]),
    (5, "2026-10-23", [(8, 20000), (9, 50000), (10, 500)]),
    (6, "2026-11-02", [(7, 800), (6, 40000), (10, 300), (11, 200)]),
    (7, "2026-11-10", [(23, 600)]),
    (0, "2026-11-18", [(3, 900), (5, 3000)]),
    (3, "2026-11-25", [(15, 800), (16, 3000), (17, 300)]),
    (4, "2026-12-01", [(22, 400), (19, 200)]),
    (1, "2026-12-04", [(0, 120000), (2, 40000), (12, 2000)]),
]

# 销售订单：客户序号, 订单日期, 仓库序号, 行（物料序号, 数量, 是否加价）
SALES_PLAN = [
    (0, "2026-09-12", 0, [(0, 30000), (4, 2000)]),
    (2, "2026-09-19", 0, [(3, 300), (5, 800)]),
    (1, "2026-09-27", 0, [(2, 15000)]),
    (3, "2026-10-08", 0, [(6, 20000), (7, 400)]),
    (5, "2026-10-13", 0, [(8, 8000), (9, 15000)]),
    (6, "2026-10-20", 0, [(12, 1500), (13, 100)]),
    (4, "2026-10-27", 0, [(18, 400), (20, 300)]),
    (7, "2026-11-04", 0, [(10, 60), (11, 80)]),
    (8, "2026-11-11", 0, [(0, 25000), (1, 20000), (2, 8000)]),
    (9, "2026-11-17", 0, [(14, 150), (15, 300)]),
    (0, "2026-11-22", 0, [(3, 250), (4, 1500)]),
    (2, "2026-11-28", 0, [(5, 600), (6, 12000)]),
    (3, "2026-12-02", 0, [(8, 5000), (9, 8000)]),
    (5, "2026-12-03", 0, [(12, 800), (16, 800)]),
    (1, "2026-12-05", 0, [(18, 300), (19, 60)]),
    (8, "2026-12-05", 0, [(7, 300)]),
]


# ---------------------------------------------------------------- 主数据
def ensure_units():
    existing = {u["code"]: u for u in call("GET", "/api/md/units/list")}
    out = {}
    for code, name in UNITS:
        if code in existing:
            out[name] = existing[code]["id"]
            STAT["skipped"] += 1
            continue
        out[name] = call("POST", "/api/md/units", {"code": code, "name": name, "status": 1})
        STAT["created"] += 1
    return out


def ensure_warehouses():
    existing = {w["code"]: w for w in call("GET", "/api/md/warehouses/list")}
    out = []
    for code, name, addr, mgr, phone in WAREHOUSES:
        if code in existing:
            out.append(existing[code])
            STAT["skipped"] += 1
            continue
        call("POST", "/api/md/warehouses",
             {"code": code, "name": name, "address": addr, "manager": mgr, "phone": phone, "status": 1})
        STAT["created"] += 1
        out.append({"id": None, "code": code, "name": name})
    # 新建的仓库需要回查 id
    refreshed = {w["code"]: w for w in call("GET", "/api/md/warehouses/list")}
    return [refreshed[w["code"]] for w in out]


def ensure_materials(units):
    existing = {m["code"]: m for m in call("GET", "/api/md/materials/list")}
    out = []
    for code, name, spec, cat, unit, buy, sale, minp, safety, batch, shelf in MATERIALS:
        if code in existing:
            out.append(existing[code])
            STAT["skipped"] += 1
            continue
        body = {
            "code": code, "name": name, "spec": spec, "category": cat,
            "unitId": units.get(unit), "unitName": unit,
            "purchasePrice": buy, "salePrice": sale, "minPrice": minp,
            "safetyStock": safety, "batchManaged": batch, "taxRate": 0.13,
            "shelfLifeDays": shelf, "status": 1,
        }
        call("POST", "/api/md/materials", body)
        STAT["created"] += 1
    refreshed = {m["code"]: m for m in call("GET", "/api/md/materials/list")}
    return [refreshed[m[0]] for m in MATERIALS]


def ensure_partners():
    cust = {c["code"]: c for c in call("GET", "/api/md/customers/list")}
    for code, name, contact, phone, addr, credit in CUSTOMERS:
        if code in cust:
            STAT["skipped"] += 1
            continue
        call("POST", "/api/md/customers", {
            "code": code, "name": name, "contact": contact, "phone": phone,
            "address": addr, "creditLimit": credit, "status": 1,
        })
        STAT["created"] += 1
    sup = {s["code"]: s for s in call("GET", "/api/md/suppliers/list")}
    for code, name, contact, phone, addr, bank, acct in SUPPLIERS:
        if code in sup:
            STAT["skipped"] += 1
            continue
        call("POST", "/api/md/suppliers", {
            "code": code, "name": name, "contact": contact, "phone": phone,
            "address": addr, "bankName": bank, "bankAccount": acct, "status": 1,
        })
        STAT["created"] += 1
    cust_list = {c["code"]: c for c in call("GET", "/api/md/customers/list")}
    sup_list = {s["code"]: s for s in call("GET", "/api/md/suppliers/list")}
    return [cust_list[c[0]] for c in CUSTOMERS], [sup_list[s[0]] for s in SUPPLIERS]


# ---------------------------------------------------------------- 单据
def batch_no(prefix, d):
    return f"{prefix}{d.replace('-', '')}"


def doc_exists(path, remark):
    """按备注判断单据是否已生成，用于重复执行时跳过。"""
    data = call("GET", f"{path}?page=1&size=200")
    rows = data["records"] if isinstance(data, dict) else data
    return any((r.get("remark") or "") == remark for r in rows)


def find_receipts(prefix):
    """按备注前缀取已存在的入库单 id，供退货/开票复用。"""
    data = call("GET", "/api/pur/receipts?page=1&size=200")
    rows = data["records"] if isinstance(data, dict) else data
    return [r["id"] for r in rows if (r.get("remark") or "").startswith(prefix)]


def load_batches(warehouse_id):
    """读取仓库现有批次余量：materialCode -> [[batchNo, qty, expiryDate], ...]"""
    rows = call("GET", "/api/inv/batches?page=1&size=200")
    pool = {}
    for r in rows:
        if r.get("warehouseId") != warehouse_id:
            continue
        if float(r.get("qty") or 0) <= 0:
            continue
        pool.setdefault(r["materialCode"], []).append(
            [r["batchNo"], float(r["qty"]), r.get("expiryDate") or "9999-12-31"])
    for v in pool.values():
        v.sort(key=lambda x: x[2])  # 先进先出（按效期）
    return pool


def pick_batches(pool, material_code, need):
    """按效期从早到晚拆批次，返回 [(batchNo, qty), ...]；不足返回 None。"""
    out, left = [], float(need)
    for item in pool.get(material_code, []):
        if left <= 0:
            break
        take = min(left, item[1])
        if take > 0:
            out.append((item[0], take))
            item[1] -= take
            left -= take
    return None if left > 1e-9 else out


def purchase_flow(materials, suppliers, warehouses):
    main_wh = warehouses[0]
    receipts = []
    for idx, (sup_i, d, lines) in enumerate(PURCHASE_PLAN):
        remark = f"{TAG}-采购订单{idx + 1:02d}"
        if doc_exists("/api/pur/orders", remark):
            receipts.extend(find_receipts(f"{TAG}-采购入库{idx + 1:02d}"))
            STAT["skipped"] += 1
            continue
        sup = suppliers[sup_i]
        items = []
        for m_i, qty in lines:
            m = materials[m_i]
            items.append({"materialId": m["id"], "qty": qty, "price": m["purchasePrice"], "unit": m["unitName"]})
        order_date = date.fromisoformat(d)
        oid = call("POST", "/api/pur/orders", {
            "supplierId": sup["id"], "orderDate": d,
            "expectDate": (order_date + timedelta(days=7)).isoformat(),
            "warehouseId": main_wh["id"], "remark": remark, "items": items,
        })
        call("POST", f"/api/pur/orders/{oid}/confirm")
        detail = call("GET", f"/api/pur/orders/{oid}")
        order_items = detail["items"]

        # 第 2、6 张分两次收货，演示分批入库
        splits = [order_items, ] if idx not in (1, 5) else [
            [it for it in order_items[:1]], [it for it in order_items[1:]],
        ]
        for s_i, part in enumerate(splits):
            if not part:
                continue
            r_items = []
            for it in part:
                qty = it["qty"] if idx not in (1, 5) else (it["qty"] if s_i == 0 else it["qty"])
                body = {"orderItemId": it["id"], "materialId": it["materialId"],
                        "qty": qty, "price": it["price"], "unit": it["unitName"]}
                mat = next(m for m in materials if m["id"] == it["materialId"])
                if mat.get("batchManaged") == 1:
                    body["batchNo"] = batch_no("P", d if s_i == 0 else
                                               (order_date + timedelta(days=3)).isoformat())
                    body["productionDate"] = (order_date - timedelta(days=15)).isoformat()
                r_items.append(body)
            receipt_date = d if s_i == 0 else (order_date + timedelta(days=3)).isoformat()
            rid = call("POST", "/api/pur/receipts", {
                "orderId": oid, "warehouseId": main_wh["id"], "receiptDate": receipt_date,
                "remark": f"{TAG}-采购入库{idx + 1:02d}-{s_i + 1}", "items": r_items,
            })
            call("POST", f"/api/pur/receipts/{rid}/confirm")
            receipts.append(rid)
            STAT["created"] += 1
    return receipts


def sales_flow(materials, customers, warehouses):
    main_wh = warehouses[0]
    shipments = []
    pool = load_batches(main_wh["id"])
    for idx, (cust_i, d, wh_i, lines) in enumerate(SALES_PLAN):
        remark = f"{TAG}-销售订单{idx + 1:02d}"
        if doc_exists("/api/sal/orders", remark):
            STAT["skipped"] += 1
            continue
        cust = customers[cust_i]
        items = []
        for m_i, qty in lines:
            m = materials[m_i]
            price = round(float(m["salePrice"]) * 1.05, 2)
            items.append({"materialId": m["id"], "qty": qty, "price": price, "unit": m["unitName"]})
        sodate = date.fromisoformat(d)
        oid = call("POST", "/api/sal/orders", {
            "customerId": cust["id"], "orderDate": d,
            "deliveryDate": (sodate + timedelta(days=3)).isoformat(),
            "warehouseId": main_wh["id"], "remark": remark, "items": items,
        })
        call("POST", f"/api/sal/orders/{oid}/confirm")
        detail = call("GET", f"/api/sal/orders/{oid}")
        s_items = []
        for it in detail["items"]:
            mat = next(m for m in materials if m["id"] == it["materialId"])
            base = {"orderItemId": it["id"], "materialId": it["materialId"],
                    "price": it["price"], "unit": it["unitName"]}
            if mat.get("batchManaged") == 1:
                # 批次物料：按现有效期先后取批次，必要时一单跨批次
                picks = pick_batches(pool, mat["code"], it["qty"])
                if not picks:
                    raise RuntimeError(f"批次余量不足：{mat['name']} 需 {it['qty']}")
                for bno, qty in picks:
                    s_items.append({**base, "qty": qty, "batchNo": bno})
            else:
                s_items.append({**base, "qty": it["qty"]})
        sid = call("POST", "/api/sal/shipments", {
            "orderId": oid, "warehouseId": main_wh["id"],
            "shipmentDate": (sodate + timedelta(days=2)).isoformat(),
            "remark": f"{TAG}-销售出库{idx + 1:02d}", "items": s_items,
        })
        call("POST", f"/api/sal/shipments/{sid}/confirm")
        shipments.append(sid)
        STAT["created"] += 1
    return shipments


def returns_flow(receipts, shipments):
    # 重复执行时上游单据已存在、不会重新创建，列表可能变短：按张数各自跳过，不抛异常
    if len(receipts) > 2:
        # 采购退货：第 3 张入库退掉第一条明细的一半
        rid = receipts[2]
        rd = call("GET", f"/api/pur/receipts/{rid}")
        items = rd.get("items") or rd.get("details") or []
        if items and not doc_exists("/api/pur/returns", f"{TAG}-采购退货01"):
            it = items[0]
            qty = max(1, float(it.get("qty", 0)) // 2)
            body = {"receiptId": rid, "returnDate": "2026-10-08", "remark": f"{TAG}-采购退货01",
                    "items": [{"receiptItemId": it["id"], "qty": qty}]}
            if it.get("batchNo"):
                body["items"][0]["batchNo"] = it["batchNo"]
            ret_id = call("POST", "/api/pur/returns", body)
            call("POST", f"/api/pur/returns/{ret_id}/confirm")
            STAT["created"] += 1

    if len(shipments) > 1:
        # 销售退货：第 2 张出库退掉第一条明细的一部分
        sid = shipments[1]
        sd = call("GET", f"/api/sal/shipments/{sid}")
        items = sd.get("items") or sd.get("details") or []
        if items and not doc_exists("/api/sal/returns", f"{TAG}-销售退货01"):
            it = items[0]
            qty = max(1, float(it.get("qty", 0)) // 3)
            body = {"shipmentId": sid, "returnDate": "2026-11-06", "remark": f"{TAG}-销售退货01",
                    "items": [{"shipmentItemId": it["id"], "qty": qty}]}
            if it.get("batchNo"):
                body["items"][0]["batchNo"] = it["batchNo"]
            ret_id = call("POST", "/api/sal/returns", body)
            call("POST", f"/api/sal/returns/{ret_id}/confirm")
            STAT["created"] += 1


def settlement_flow(customers, suppliers):
    # 收供应商款（付款）
    for i, sup in enumerate(suppliers[:6]):
        if doc_exists("/api/fin/settlements", f"{TAG}-付款{i + 1:02d}"):
            STAT["skipped"] += 1
            continue
        opens = call("GET", f"/api/fin/arap/open?partnerId={sup['id']}&type=AP")
        if not opens:
            continue
        it = opens[0]
        amt = round(float(it["balance"]) * 0.6, 2)
        if amt <= 0:
            continue
        call("POST", "/api/fin/settlements", {
            "type": "PAYMENT", "partnerType": "SUPPLIER", "partnerId": sup["id"],
            "method": "BANK", "settleDate": f"2026-11-{(10 + i):02d}",
            "remark": f"{TAG}-付款{i + 1:02d}",
            "items": [{"arApId": it["id"], "amount": amt}],
        })
        STAT["created"] += 1

    # 收客户款（收款）
    for i, cust in enumerate(customers[:7]):
        if doc_exists("/api/fin/settlements", f"{TAG}-收款{i + 1:02d}"):
            STAT["skipped"] += 1
            continue
        opens = call("GET", f"/api/fin/arap/open?partnerId={cust['id']}&type=AR")
        if not opens:
            continue
        it = opens[0]
        amt = round(float(it["balance"]) * 0.55, 2)
        if amt <= 0:
            continue
        call("POST", "/api/fin/settlements", {
            "type": "RECEIPT", "partnerType": "CUSTOMER", "partnerId": cust["id"],
            "method": "BANK", "settleDate": f"2026-11-{(14 + i):02d}",
            "remark": f"{TAG}-收款{i + 1:02d}",
            "items": [{"arApId": it["id"], "amount": amt}],
        })
        STAT["created"] += 1


def invoice_flow(receipts, shipments, suppliers, customers):
    plans = []
    # 进项：对前 3 张入库单开票
    for i, rid in enumerate(receipts[:3]):
        d = call("GET", f"/api/pur/receipts/{rid}")
        head = d.get("receipt") or d
        total = float(head.get("totalAmount") or 0)
        if total <= 0:
            continue
        plans.append(("IN", "PUR_RECEIPT", rid, head, suppliers[i % len(suppliers)], total))
    # 销项：对前 3 张出库单开票
    for i, sid in enumerate(shipments[:3]):
        d = call("GET", f"/api/sal/shipments/{sid}")
        head = d.get("shipment") or d
        total = float(head.get("totalAmount") or 0)
        if total <= 0:
            continue
        plans.append(("OUT", "SAL_SHIPMENT", sid, head, customers[i % len(customers)], total))

    for i, (direction, source_type, source_id, head, partner, total) in enumerate(plans):
        if doc_exists("/api/fin/invoices", f"{TAG}-发票{i + 1:02d}"):
            STAT["skipped"] += 1
            continue
        ex_tax = round(total / 1.13, 2)
        tax = round(total - ex_tax, 2)
        prefix = "IN" if direction == "IN" else "OUT"
        inv_id = call("POST", "/api/fin/invoices", {
            "direction": direction, "invoiceType": "SPECIAL",
            "invoiceNo": f"{prefix}2026{i + 1:05d}",
            "invoiceCode": "3700202600" + f"{i + 1:02d}",
            "partnerId": partner["id"], "partnerName": partner["name"],
            "invoiceDate": head.get("bizDate") or head.get("receiptDate") or head.get("shipmentDate"),
            "amountExTax": ex_tax, "taxRate": 0.13, "taxAmount": tax, "totalAmount": total,
            "remark": f"{TAG}-发票{i + 1:02d}",
        })
        STAT["created"] += 1
        if i % 2 == 0:  # 一半发票做勾稽，另一半留未勾稽状态
            call("POST", "/api/fin/invoices/match", {
                "invoiceId": inv_id,
                "links": [{"sourceType": source_type, "sourceId": source_id,
                           "sourceNo": head.get("docNo"), "amount": total}],
            })
            STAT["created"] += 1


def stock_ops_flow(materials, warehouses):
    main_wh, south_wh = warehouses[0], warehouses[1]

    # 盘亏 2 张、盘盈 1 张
    losses = [(materials[6], 5, "库存盘点差异-螺丝少 5 个"),
              (materials[13], 1, "气泡膜破损报损 1 卷")]
    for i, (m, qty, reason) in enumerate(losses):
        remark = f"{TAG}-盘亏单{i + 1:02d}"
        if doc_exists("/api/inv/adjustments", remark):
            STAT["skipped"] += 1
            continue
        aid = call("POST", "/api/inv/adjustments", {
            "adjustType": "LOSS", "warehouseId": main_wh["id"],
            "adjustDate": "2026-11-20", "reason": reason,
            "remark": remark, "items": [{"materialId": m["id"], "qty": qty}],
        })
        call("POST", f"/api/inv/adjustments/{aid}/confirm")
        STAT["created"] += 1
    aid = call("POST", "/api/inv/adjustments", {
        "adjustType": "PROFIT", "warehouseId": main_wh["id"],
        "adjustDate": "2026-11-21", "reason": "盘点发现纸箱多出 20 个",
        "remark": f"{TAG}-盘盈单", "items": [{"materialId": materials[12]["id"], "qty": 20,
                                              "price": materials[12]["purchasePrice"]}],
    }) if not doc_exists("/api/inv/adjustments", f"{TAG}-盘盈单") else None
    if aid:
        call("POST", f"/api/inv/adjustments/{aid}/confirm")
        STAT["created"] += 1

    # 仓库调拨 3 张
    transfers = [
        ("2026-11-15", [(materials[12], 200), (materials[16], 300)]),
        ("2026-11-26", [(materials[0], 10000)]),
        ("2026-12-03", [(materials[18], 100)]),
    ]
    for i, (d, lines) in enumerate(transfers):
        if doc_exists("/api/inv/transfers", f"{TAG}-调拨{i + 1:02d}"):
            STAT["skipped"] += 1
            continue
        pool = load_batches(main_wh["id"])
        t_items = []
        for m, qty in lines:
            row = {"materialId": m["id"], "qty": qty}
            if m.get("batchManaged") == 1:
                # 批次物料调拨必须指定批次，否则后端按参数错误拦截
                picks = pick_batches(pool, m["code"], qty)
                if not picks:
                    raise RuntimeError(f"调拨批次不足：{m['name']}")
                row["qty"], row["batchNo"] = picks[0][1], picks[0][0]
            t_items.append(row)
        tid = call("POST", "/api/inv/transfers", {
            "fromWarehouseId": main_wh["id"], "toWarehouseId": south_wh["id"],
            "transferDate": d, "remark": f"{TAG}-调拨{i + 1:02d}",
            "items": t_items,
        })
        call("POST", f"/api/inv/transfers/{tid}/confirm")
        STAT["created"] += 1


def main():
    login()
    units = ensure_units()
    warehouses = ensure_warehouses()
    materials = ensure_materials(units)
    customers, suppliers = ensure_partners()
    receipts = purchase_flow(materials, suppliers, warehouses)
    shipments = sales_flow(materials, customers, warehouses)
    returns_flow(receipts, shipments)
    settlement_flow(customers, suppliers)
    invoice_flow(receipts, shipments, suppliers, customers)
    stock_ops_flow(materials, warehouses)
    print(f"完成：新增 {STAT['created']} 条，跳过已存在 {STAT['skipped']} 条")

    # 结果概览
    for path in ["/api/md/materials", "/api/md/customers", "/api/md/suppliers",
                 "/api/pur/orders", "/api/pur/receipts", "/api/sal/orders", "/api/sal/shipments",
                 "/api/fin/invoices"]:
        total = call("GET", path + "?page=1&size=1")["total"]
        print(f"  {path:26s} {total}")


if __name__ == "__main__":
    main()
