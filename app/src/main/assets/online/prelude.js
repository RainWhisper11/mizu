// 宿主环境垫片：同步 Promise + 定时器队列 + 调用入口
var console = {
  log: function () {},
  warn: function () {},
  error: function () {}
};

var __timers = [];
function setTimeout(fn, ms) {
  __timers.push(fn);
  return __timers.length;
}
function clearTimeout(id) {}

(function (g) {
  function adopt(pr, v, resolve, reject) {
    if (v && (typeof v === 'object' || typeof v === 'function')) {
      var th = v.then;
      if (typeof th === 'function') {
        var called = false;
        try {
          th.call(v, function (x) {
            if (called) return;
            called = true;
            adopt(pr, x, resolve, reject);
          }, function (e) {
            if (called) return;
            called = true;
            reject(e);
          });
        } catch (e) {
          if (!called) { called = true; reject(e); }
        }
        return;
      }
    }
    resolve(v);
  }

  function P(exec) {
    this.s = 0;
    this.v = undefined;
    this.cbs = [];
    var self = this;
    var settled = false;
    function res(v) {
      if (settled) return;
      settled = true;
      adopt(self, v, function (x) { self._go(1, x); }, function (e) { self._go(2, e); });
    }
    function rej(e) {
      if (settled) return;
      settled = true;
      self._go(2, e);
    }
    try { exec(res, rej); } catch (e) { rej(e); }
  }

  P.prototype._go = function (state, val) {
    if (this.s) return;
    this.s = state;
    this.v = val;
    var cbs = this.cbs;
    this.cbs = null;
    if (!cbs) return;
    for (var i = 0; i < cbs.length; i++) {
      try { cbs[i](); } catch (e) {}
    }
  };

  P.prototype.then = function (onF, onR) {
    var self = this;
    return new P(function (res, rej) {
      function run() {
        var fn = self.s === 1 ? onF : onR;
        if (typeof fn !== 'function') {
          if (self.s === 1) res(self.v); else rej(self.v);
          return;
        }
        try { res(fn(self.v)); } catch (e) { rej(e); }
      }
      if (self.s) run(); else self.cbs.push(run);
    });
  };

  P.prototype['catch'] = function (onR) { return this.then(null, onR); };
  P.prototype['finally'] = function (fn) {
    return this.then(function (v) { fn(); return v; }, function (e) { fn(); throw e; });
  };

  P.resolve = function (v) {
    if (v instanceof P) return v;
    return new P(function (res) { res(v); });
  };
  P.reject = function (e) { return new P(function (res, rej) { rej(e); }); };
  P.all = function (arr) {
    return new P(function (res, rej) {
      var n = arr.length, out = new Array(n), left = n;
      if (!n) return res(out);
      for (var i = 0; i < n; i++) {
        (function (idx) {
          P.resolve(arr[idx]).then(function (v) {
            out[idx] = v;
            if (--left === 0) res(out);
          }, rej);
        })(i);
      }
    });
  };
  P.race = function (arr) {
    return new P(function (res, rej) {
      for (var i = 0; i < arr.length; i++) P.resolve(arr[i]).then(res, rej);
    });
  };

  g.Promise = P;
})(this);

var module = { exports: {} };
function require(name) { throw new Error('未提供模块：' + name); }

// 单平台搜索：直接复用插件内部的各源搜索函数，避免一次拉四个源拖慢首屏
function __searchSource(source, keyword, page) {
  var fn = null;
  if (source === 'kw') fn = searchKuwo;
  else if (source === 'wy') fn = searchNetease;
  else if (source === 'tx') fn = searchQQ;
  else if (source === 'kg') fn = searchKugou;
  if (typeof fn !== 'function') return { isEnd: true, data: [] };

  return fn(keyword, page).then(function (r) {
    var list = (r && r.list) || [];
    var total = (r && r.total) || 0;
    return fillCovers(list).then(function () {
      return {
        isEnd: list.length < SEARCH_LIMIT || (total > 0 && page * SEARCH_LIMIT >= total),
        data: list
      };
    });
  }, function (e) {
    if (page > 1) return { isEnd: true, data: [] };
    throw e;
  });
}

// 宿主调用入口：跑完 Promise 链后返回 JSON 字符串
function __call(name, argsJson, maxSteps) {
  var out;
  try {
    var args = JSON.parse(argsJson);
    var fn = (name === '__searchSource') ? __searchSource : module.exports[name];
    if (typeof fn !== 'function') {
      out = { ok: false, error: '缺少方法 ' + name };
    } else {
      var p = fn.apply(module.exports, args);
      var steps = 0;
      var limit = maxSteps || 4000;
      var stuck = false;
      while (p && p.s === 0) {
        if (!__timers.length || steps++ > limit) {
          stuck = true;
          break;
        }
        var t = __timers.shift();
        try { t(); } catch (e) {}
      }
      if (stuck) {
        out = { ok: false, error: '未决 Promise（剩余定时器 ' + __timers.length + '）' };
      } else if (p && p.s === 2) {
        var err = p.v;
        out = { ok: false, error: String((err && err.message) || err) };
      } else {
        out = { ok: true, data: p ? p.v : null };
      }
    }
  } catch (e) {
    out = { ok: false, error: String((e && e.message) || e) };
  }
  // 本次调用结束后不再需要的超时定时器一并清掉，避免越积越多拖慢后续调用
  __timers.length = 0;
  try {
    return JSON.stringify(out);
  } catch (e2) {
    return JSON.stringify({ ok: false, error: '结果无法序列化：' + e2 });
  }
}
