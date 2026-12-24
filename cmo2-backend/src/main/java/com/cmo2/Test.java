package com.cmo2;


//https://john:pass123@api.example.com:8443/v1/users/123/orders?status=active&limit=10#order-details
//



// select c.id, c.name from customer c where c NOT EXIST (select 1 from order o where o.id = c.id)

//select salary from (select salary, dense_rank() over (order by salary desc) as rnk from employee) where rnk =2;



import java.util.*;



public class Test {
    public static void main(String[] args) {


    }
}



